package app.phalanx.signer

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyInfo
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory

/** Where the keys that encrypt seals live. On a phone that is Android's Keystore; tests use a stand-in. */
interface SealKeys {
    /** A new AES-256 key for GCM, which must not leave this place. */
    fun create(name: String): SecretKey

    /** The key, or null if it no longer exists. */
    fun find(name: String): SecretKey?

    fun names(): Set<String>

    /** Destroys the key for good. */
    fun destroy(name: String)
}

enum class KeyProtection { SecureHardware, Software }

/** Keys made inside the phone's Keystore. Android never backs them up or moves them to another phone. */
class KeystoreKeys : SealKeys {
    private val store: KeyStore = KeyStore.getInstance(PROVIDER).apply { load(null) }

    override fun create(name: String): SecretKey {
        val spec = KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setKeySize(256)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, PROVIDER).run {
            init(spec)
            generateKey()
        }
    }

    override fun find(name: String) = store.getKey(name, null) as SecretKey?

    override fun names() = store.aliases().toList().toSet()

    override fun destroy(name: String) = store.deleteEntry(name)

    /** Where this phone keeps such keys. Emulators and some old phones only have software. */
    fun protection(): KeyProtection {
        val name = "phalanx.probe"
        val key = create(name)
        try {
            val info = SecretKeyFactory.getInstance(key.algorithm, PROVIDER).getKeySpec(key, KeyInfo::class.java) as KeyInfo
            @Suppress("DEPRECATION") // Its replacement starts at Android 12.
            val isHardware = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                info.securityLevel == KeyProperties.SECURITY_LEVEL_TRUSTED_ENVIRONMENT ||
                    info.securityLevel == KeyProperties.SECURITY_LEVEL_STRONGBOX
            } else {
                info.isInsideSecureHardware
            }
            return if (isHardware) KeyProtection.SecureHardware else KeyProtection.Software
        } finally {
            destroy(name)
        }
    }

    private companion object {
        const val PROVIDER = "AndroidKeyStore"
    }
}
