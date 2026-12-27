package app.phalanx.messagingtest

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** One text in [file], encrypted with a [key] that can't leave this phone. */
class SecretFile(private val file: File, private val key: () -> SecretKey) {
    /** Null if nothing was saved. Something that can't be read is an error, so that nobody mistakes it for a new start. */
    fun load(): String? {
        if (!file.exists()) return null
        val bytes = file.readBytes()
        try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            // The name is part of what is protected, so that two files can't be swapped.
            cipher.updateAAD(file.name.encodeToByteArray())
            return cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES).decodeToString()
        } catch (e: GeneralSecurityException) {
            throw IOException("Can't decrypt ${file.name}", e)
        } catch (e: IllegalArgumentException) {
            throw IOException("${file.name} is damaged", e)
        }
    }

    /** Replaces the old text completely or not at all, even if the phone switches off meanwhile. */
    fun save(text: String) {
        val bytes = try {
            val cipher = Cipher.getInstance(CIPHER)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(file.name.encodeToByteArray())
            cipher.iv + cipher.doFinal(text.encodeToByteArray())
        } catch (e: GeneralSecurityException) {
            throw IOException("Can't encrypt ${file.name}", e)
        }
        val new = File(file.path + ".new")
        FileOutputStream(new).use {
            it.write(bytes)
            it.fd.sync()
        }
        Files.move(new.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private companion object {
        const val CIPHER = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}

private const val ALIAS = "messages-test"

fun keystoreKey(): SecretKey {
    val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
    val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
        .setKeySize(256)
        .build()
    return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
}
