package app.phalanx.signer

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The vaults that are open now. A vault can only be open once, and both making a wallet and paying from it need it, so
 * they share this. Use everything here inside [exclusive], except [closeAll].
 */
class OpenVaults(private val store: VaultStore, private val io: CoroutineDispatcher = Dispatchers.IO) {
    private val lock = Mutex()
    private val vaults = mutableMapOf<String, Vault>()

    /** One at a time, because a vault's answer often leads to the next question. */
    suspend fun <T> exclusive(action: suspend () -> T): T = withContext(io) { lock.withLock { action() } }

    fun names() = store.names()

    /** The vault if it is already open. */
    operator fun get(name: String): Vault? = vaults[name]

    fun open(name: String): Vault = vaults.getOrPut(name) { store.open(name) }

    fun create(name: String): Vault = store.create(name).also { vaults[name] = it }

    fun close(name: String) {
        vaults.remove(name)?.close()
    }

    /** Closes it first if needed. See [VaultStore.delete]. */
    fun delete(name: String) {
        close(name)
        store.delete(name)
    }

    /** Forgets the secrets in memory. Also works for a caller that was just cancelled. */
    suspend fun closeAll() = withContext(NonCancellable + io) { lock.withLock { vaults.keys.toList().forEach(::close) } }
}
