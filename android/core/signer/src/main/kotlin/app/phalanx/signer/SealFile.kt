package app.phalanx.signer

import android.security.keystore.KeyPermanentlyInvalidatedException
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.security.UnrecoverableKeyException
import java.util.UUID
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/**
 * Keeps one vault's seal in [file], encrypted by a Keystore key that is replaced on every [store].
 *
 * The old key is destroyed before [store] returns. That makes every earlier copy of the app's files
 * impossible to open, wherever it was kept, so used signing nonces can't come back.
 *
 * [vault] names the keys, and must never be used for two vaults.
 */
class SealFile(private val file: File, vault: String, private val keys: SealKeys) : KeyKeeper {
    private val prefix = "phalanx.seal.$vault."

    override fun load(): Seal? = keeping {
        if (!file.exists()) return@keeping null
        val bytes = file.readBytes()
        if (bytes.size != SIZE || bytes[0] != VERSION) throw KeeperException.KeyGone()
        val id = bytes.copyOfRange(1, 1 + ID)
        val key = keys.find(name(id)) ?: throw KeeperException.KeyGone()
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG * 8, bytes, 1 + ID, IV))
        cipher.updateAAD(label(id))
        val plain = cipher.doFinal(bytes, 1 + ID + IV, SIZE - 1 - ID - IV)
        // A crash can leave one more key behind: the last one, or the next.
        destroyAllBut(name(id))
        Seal(plain.copyOf(DB_KEY), ByteBuffer.wrap(plain, DB_KEY, Long.SIZE_BYTES).long.toULong()).also { plain.fill(0) }
    }

    override fun store(seal: Seal) = keeping {
        require(seal.dbKey.size == DB_KEY)
        val id = UUID.randomUUID().let { ByteBuffer.allocate(ID).putLong(it.mostSignificantBits).putLong(it.leastSignificantBits).array() }
        val cipher = Cipher.getInstance(AES)
        cipher.init(Cipher.ENCRYPT_MODE, keys.create(name(id)))
        check(cipher.iv.size == IV)
        cipher.updateAAD(label(id))
        val plain = ByteBuffer.allocate(DB_KEY + Long.SIZE_BYTES).put(seal.dbKey).putLong(seal.generation.toLong()).array()
        val hidden = cipher.doFinal(plain)
        plain.fill(0)
        replaceFile(byteArrayOf(VERSION) + id + cipher.iv + hidden)
        destroyAllBut(name(id))
    }

    /** Makes the vault impossible to open, before its files are deleted. */
    fun destroy() = keeping { destroyAllBut(null) }

    private fun name(id: ByteArray) = prefix + id.joinToString("") { "%02x".format(it) }

    /** Ties the seal to this vault, so one vault's seal can't be put in place of another's. */
    private fun label(id: ByteArray) = name(id).toByteArray()

    private fun destroyAllBut(current: String?) {
        fun old() = keys.names().filter { it.startsWith(prefix) && it != current }
        old().forEach(keys::destroy)
        check(old().isEmpty()) { "an old key could not be destroyed" }
    }

    /** After this returns, the new contents survive a power cut. */
    private fun replaceFile(bytes: ByteArray) {
        val new = File(file.path + ".new")
        FileOutputStream(new).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(new.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        FileChannel.open(file.absoluteFile.parentFile!!.toPath(), StandardOpenOption.READ).use { it.force(true) }
    }

    /** Rust only understands [KeeperException]. Anything unexpected keeps the vault closed. */
    private fun <T> keeping(action: () -> T): T = try {
        action()
    } catch (e: KeeperException) {
        throw e
    } catch (_: AEADBadTagException) {
        throw KeeperException.KeyGone()
    } catch (_: KeyPermanentlyInvalidatedException) {
        throw KeeperException.KeyGone()
    } catch (_: UnrecoverableKeyException) {
        throw KeeperException.Unavailable("the key can't be read")
    } catch (e: Exception) {
        throw KeeperException.Unavailable(e.message ?: e.javaClass.simpleName)
    }

    private companion object {
        const val AES = "AES/GCM/NoPadding"
        const val VERSION: Byte = 1
        const val ID = 16
        const val IV = 12
        const val TAG = 16
        const val DB_KEY = 32
        const val SIZE = 1 + ID + IV + DB_KEY + Long.SIZE_BYTES + TAG
    }
}
