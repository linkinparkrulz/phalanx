package app.phalanx.signer

import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/** Stands in for the phone's Keystore: copying a vault's folder doesn't copy these. */
class FakeKeys : SealKeys {
    val keys = mutableMapOf<String, SecretKey>()
    var canDestroy = true
    var onCreate: () -> Unit = {}

    override fun create(name: String): SecretKey {
        onCreate()
        return KeyGenerator.getInstance("AES").run { init(256); generateKey() }.also { keys[name] = it }
    }
    override fun find(name: String) = keys[name]
    override fun names() = keys.keys.toSet()
    override fun destroy(name: String) {
        if (canDestroy) keys.remove(name)
    }
}
