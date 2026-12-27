package app.phalanx.dojo

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

/** What the PayNym directory says about a payment code. Either part is null if it has none or couldn't be reached. */
class PayNymProfile(
    /** Starts with a plus sign. */
    val name: String?,
    /** A PNG file, not yet decoded. */
    val picture: ByteArray?,
)

/**
 * The public PayNym directory, through Tor only. The rules are adapted from Sentinel's PayNymLookup (public domain). The
 * directory isn't proof: a signature proves a payment code, and the directory says which name and picture go with it.
 */
class PayNym internal constructor(private val url: HttpUrl, tor: () -> InetSocketAddress?) {
    constructor(tor: Tor) : this(ADDRESS.toHttpUrl(), tor::socks)

    private val http = OnionHttp(tor)

    fun close() = http.close()

    suspend fun find(code: String): PayNymProfile {
        if (notificationAddresses(code).isEmpty()) return PayNymProfile(null, null)
        return coroutineScope {
            val name = async { orNull { name(code) } }
            val picture = async { orNull { picture(code) } }
            PayNymProfile(name.await(), picture.await())
        }
    }

    private suspend fun <T> orNull(action: suspend () -> T?) = try {
        action()
    } catch (_: DojoException) {
        null
    }

    private suspend fun name(code: String): String? {
        val body = json.encodeToString(Question(code)).toRequestBody("application/json".toMediaType())
        val address = url.newBuilder().addPathSegments("api/v1/nym").build()
        // The answer also lists everyone who follows this PayNym.
        val nym = http.send(address, body, maxBytes = 1024 * 1024, timeout = TIMEOUT).require<Nym>()
        if (nym.codes.none { it.code == code } || !NAME.matches(nym.nymName)) return null
        return "+" + nym.nymName.removePrefix("+")
    }

    private suspend fun picture(code: String): ByteArray? {
        val address = url.newBuilder().addPathSegment(code).addPathSegment("avatar").build()
        var answer = get(address)
        if (answer.code in REDIRECTS) {
            val target = answer.location?.let(address::resolve)
            val isSameSite = target != null && target.scheme == url.scheme && target.host == url.host && target.port == url.port
            if (!isSameSite) return null
            answer = get(target)
        }
        val isPng = answer.body.size > PNG.size && PNG.indices.all { answer.body[it] == PNG[it] }
        return answer.body.takeIf { answer.code == 200 && isPng }
    }

    private suspend fun get(address: HttpUrl) = http.send(address, maxBytes = MAX_PICTURE_BYTES, timeout = TIMEOUT)

    @Serializable
    private class Question(val nym: String)

    @Serializable
    private class Nym(val nymName: String, val codes: List<Code>)

    @Serializable
    private class Code(val code: String? = null)

    internal companion object {
        /** From Sentinel's source. */
        const val ADDRESS = "http://paynym25chftmsywv4v2r67agbrr62lcxagsf4tymbzpeeucucy2ivad.onion/"
        const val MAX_PICTURE_BYTES = 2 * 1024 * 1024
        private val TIMEOUT = 25.seconds
        private val REDIRECTS = setOf(301, 302, 307, 308)
        private val NAME = Regex("\\+?[A-Za-z0-9._-]{1,64}")
        private val PNG = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    }
}
