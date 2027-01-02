package app.phalanx.wallet

import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.phalanx.phone.SecretFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Keeps other people who hold this phone out of the app. It doesn't encrypt anything by itself: the Keystore does that,
 * with or without a PIN. [now] is time since the phone was switched on, which nobody can set.
 */
class AppLock(private val file: File, key: () -> SecretKey, private val now: () -> Long = SystemClock::elapsedRealtime) {
    private val secret = SecretFile(file, key)
    private val lock = Mutex()
    private var leftAt: Long? = null

    var isOn by mutableStateOf(file.exists())
        private set
    var isOpen by mutableStateOf(!isOn)
        private set

    /** When the next try is allowed, by [now]. */
    private var nextTryAt by mutableLongStateOf(0)

    enum class Answer { Right, Wrong, TooSoon, Broken }

    /** Whole seconds until the next try is allowed. */
    fun secondsLeft() = ((nextTryAt - now()).coerceAtLeast(0) + 999) / 1000

    /** Finds out whether earlier wrong tries still count. */
    suspend fun look() = lock.withLock {
        try {
            withContext(Dispatchers.IO) { read() }?.let { nextTryAt = now() + it.left() }
        } catch (_: IOException) {
            // The first try says so.
        }
    }

    suspend fun check(pin: String): Answer = lock.withLock {
        try {
            withContext(Dispatchers.IO) {
                val saved = read() ?: return@withContext Answer.Broken
                if (saved.left() > 0) {
                    nextTryAt = now() + saved.left()
                    return@withContext Answer.TooSoon
                }
                // Counted before it is checked, so that closing the app in time doesn't give another try.
                val counted = saved.copy(failures = saved.failures + 1, failedAt = now())
                write(counted)
                if (!MessageDigest.isEqual(hash(pin, saved.salt.hexToByteArray()), saved.hash.hexToByteArray())) {
                    nextTryAt = now() + counted.left()
                    return@withContext Answer.Wrong
                }
                write(saved.copy(failures = 0))
                Answer.Right
            }
        } catch (_: IOException) {
            Answer.Broken
        }
    }

    suspend fun open(pin: String): Answer = check(pin).also { if (it == Answer.Right) isOpen = true }

    /** Whoever asks for this has given the old PIN, if there was one. False if it couldn't be saved. */
    suspend fun set(pin: String): Boolean = lock.withLock {
        try {
            withContext(Dispatchers.IO) {
                val salt = ByteArray(16).also(SecureRandom()::nextBytes)
                write(Saved(salt.toHexString(), hash(pin, salt).toHexString()))
            }
            isOn = true
            true
        } catch (_: IOException) {
            false
        }
    }

    suspend fun turnOff() = lock.withLock {
        withContext(Dispatchers.IO) { file.delete() }
        isOn = file.exists()
    }

    fun left() {
        leftAt = now()
    }

    /** People leave for a moment to share a card, choose a file or compare a code. */
    fun returned() {
        if (isOn && leftAt?.let { now() - it >= GRACE } == true) isOpen = false
        leftAt = null
    }

    @Serializable
    private data class Saved(val salt: String, val hash: String, val failures: Int = 0, val failedAt: Long = 0)

    /** How long is left to wait, in milliseconds. After a restart only the time since then is known to have passed. */
    private fun Saved.left(): Long {
        if (failures < FREE_TRIES) return 0
        val wait = minOf(30.seconds * (1 shl minOf(failures - FREE_TRIES, 10)), 1.hours).inWholeMilliseconds
        val passed = if (now() >= failedAt) now() - failedAt else now()
        return (wait - passed).coerceAtLeast(0)
    }

    private fun read(): Saved? = secret.load()?.let {
        try {
            Json.decodeFromString(Saved.serializer(), it)
        } catch (e: IllegalArgumentException) {
            throw IOException("Saved by another version", e)
        }
    }

    private fun write(new: Saved) = secret.save(Json.encodeToString(Saved.serializer(), new))

    private fun hash(pin: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(PBEKeySpec(pin.toCharArray(), salt, 100_000, 256)).encoded

    companion object {
        const val DIGITS = 6
        private const val FREE_TRIES = 5
        private val GRACE = 1.minutes.inWholeMilliseconds

        /** Null if [pin] will do. */
        fun weakness(pin: String): String? {
            val steps = pin.zipWithNext { a, b -> b - a }.distinct()
            return if (steps.size == 1 && steps.single() in -1..1) "That one is easy to guess. Choose another." else null
        }
    }
}
