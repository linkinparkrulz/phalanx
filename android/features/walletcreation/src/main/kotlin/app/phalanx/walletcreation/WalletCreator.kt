package app.phalanx.walletcreation

import app.phalanx.collaboration.CollaborationError
import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.SessionId
import app.phalanx.signer.Chain
import app.phalanx.signer.Descriptors
import app.phalanx.signer.Event
import app.phalanx.signer.Member
import app.phalanx.signer.Network
import app.phalanx.signer.Plan
import app.phalanx.signer.Stage
import app.phalanx.signer.Vault
import app.phalanx.signer.VaultException
import app.phalanx.signer.VaultStore
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest
import java.util.Base64
import kotlin.time.Duration.Companion.seconds

/** What this phone's part of a session's wallet is doing. */
sealed interface WalletProgress {
    data object MakingKeys : WalletProgress

    /** People compare [code] outside the app. [everyoneMatches] once every phone has reported the same setup. */
    data class CompareCode(val code: String, val everyoneMatches: Boolean) : WalletProgress

    /** The code is confirmed. The phones save their shares and prepare for signing later. */
    data object Finishing : WalletProgress

    /** Only shown once everybody has the same wallet, so that nobody pays in too early. */
    data class Made(val address: String, val descriptor: String) : WalletProgress

    /** The wallet was made, but this phone can't open its share. */
    data class Unusable(val reason: String) : WalletProgress
}

/**
 * Makes the wallet that the people in a session agreed on. It carries letters between the session and this phone's
 * [Vault], which does all the cryptography.
 *
 * Nobody hands out the plan. Each phone writes it from the terms that everyone accepted and the keys that everyone sent
 * directly, and the vaults compare their plans before anyone sees a code. So an inviter can't swap anything.
 */
class WalletCreator(
    private val manager: CollaborationManager,
    private val store: VaultStore,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val lock = Mutex()
    private val open = mutableMapOf<SessionId, Vault>()

    /** The last letter to each person, by session and contact, so that the same one isn't sent twice. */
    private val sent = mutableMapOf<Pair<SessionId, String>, ByteArray>()
    private val state = MutableStateFlow<Map<SessionId, WalletProgress>>(emptyMap())
    val wallets = state.asStateFlow()

    /** Counts up to have every session looked at again. */
    private val looks = MutableStateFlow(0)

    /** Works on every session until it is cancelled. It needs no connection itself. */
    suspend fun run(): Unit = try {
        coroutineScope {
            combine(manager.sessions, looks) { sessions, _ -> sessions }.collect { sessions ->
                val isSaved = sessions.map { attempt(it.id) }.all { it }
                if (!isSaved) launch {
                    delay(RETRY_AFTER)
                    looks.update { it + 1 }
                }
            }
        }
    } finally {
        withContext(NonCancellable + io) { lock.withLock { open.keys.toList().forEach(::close) } }
    }

    /** The owner compared [code] with everybody, and it's the same. */
    suspend fun confirmCode(id: SessionId, code: String) = exclusive {
        val session = session(id)?.takeIf { it.state == CollaborationState.IN_PROGRESS } ?: return@exclusive
        val vault = open[id] ?: return@exclusive
        guarded(session) {
            val stage = vault.status().stage
            if (stage != Stage.CompareCode(code, everyoneMatches = true)) return@guarded
            manager.confirmCode(id)
            vault.confirmCode()
            looks.update { it + 1 }
        }
    }

    suspend fun codeIsDifferent(id: SessionId) = manager.fail(id, CollaborationError.DIFFERENT_CODE)

    /** Destroys this phone's share for good, and hides the session. Only for a session that is over. */
    suspend fun delete(id: SessionId) {
        exclusive { if (session(id)?.state?.isOver == true) destroy(id) }
        manager.dismiss(id)
    }

    /** False if something couldn't be saved, and it should be tried again. */
    private suspend fun attempt(id: SessionId): Boolean = try {
        // The list may be older than what an earlier step changed.
        exclusive { session(id)?.let { step(it) } }
        true
    } catch (_: IOException) {
        false
    }

    private suspend fun step(session: CollaborationSession) {
        when {
            session.state == CollaborationState.COMPLETED -> show(session)
            // Someone may have told others that the wallet is ready, so a share that could count stays until its owner deletes it.
            session.state.isOver -> if (session.isReady) close(session.id) else destroy(session.id)
            session.state == CollaborationState.IN_PROGRESS -> guarded(session) { advance(session, vault(session)) }
        }
    }

    private suspend fun advance(session: CollaborationSession, vault: Vault) {
        val status = vault.status()
        if (session.self !in session.devices) {
            manager.offerDevice(session.id, status.device)
            show(session.id, WalletProgress.MakingKeys)
            return
        }
        if (session.devices.size < session.terms.participants.size) return show(session.id, WalletProgress.MakingKeys)
        if (status.stage == Stage.NoPlan) vault.join(plan(session))
        for (letter in session.letters) vault.receive(letter.from.value, decode(letter.content))
        // Before any letter goes out, or someone else's answer to it would hide the reason.
        (vault.status().stage as? Stage.Failed)?.let { return manager.fail(session.id, CollaborationError.SETUP_FAILED, it.reason) }
        val refusal = vault.takeEvents().firstNotNullOfOrNull { it as? Event.MessageRefused }

        val letters = session.others.mapNotNull { person ->
            val bytes = vault.letterFor(person.value)?.bytes ?: return@mapNotNull null
            if (sent[session.id to person.value].contentEquals(bytes)) null else person to bytes
        }.toMap()
        if (letters.isNotEmpty() || session.letters.isNotEmpty()) {
            manager.exchange(session.id, session.letters.map { it.id }.toSet(), letters)
            for ((person, bytes) in letters) sent[session.id to person.value] = bytes
        }

        val stage = vault.status().stage
        when {
            stage == Stage.Ready -> {
                show(session.id, WalletProgress.Finishing)
                manager.walletReady(session.id, fingerprint(vault.descriptors()))
            }
            // The vault dropped something it can't do without, so the setup would only hang.
            refusal != null ->
                manager.fail(session.id, CollaborationError.SETUP_FAILED, "${refusal.contact} sent something wrong: ${refusal.reason}")
            stage is Stage.CompareCode -> show(session.id, WalletProgress.CompareCode(stage.code, stage.everyoneMatches))
            stage == Stage.Linking -> show(session.id, WalletProgress.Finishing)
            else -> show(session.id, WalletProgress.MakingKeys)
        }
    }

    private fun plan(session: CollaborationSession) = Plan(
        // Everybody has the same terms, and a hash of them includes the session's random ID.
        setupId = session.fingerprint.hexToByteArray().copyOf(SETUP_ID_BYTES),
        network = when (session.terms.network) {
            "testnet4" -> Network.TESTNET4
            "regtest" -> Network.REGTEST
            else -> throw VaultException.Invalid("wallets can only be made on a test network")
        },
        name = session.terms.walletName,
        threshold = session.terms.threshold.toUShort(),
        members = session.terms.participants.map { Member(it.value, session.devices.getValue(it)) },
        isRecovery = false,
    )

    /** Making a wallet can't outlive a problem with the vault. A wallet that is ready isn't touched. */
    private suspend fun guarded(session: CollaborationSession, action: suspend () -> Unit) = try {
        action()
    } catch (e: VaultException.InUse) {
        throw stillOpen(e)
    } catch (e: VaultException) {
        close(session.id)
        if (session.isReady) show(session.id, WalletProgress.Unusable(explain(e)))
        else manager.fail(session.id, CollaborationError.SETUP_FAILED, explain(e))
    }

    private fun show(session: CollaborationSession) {
        val name = session.id.value
        if (state.value[session.id] is WalletProgress.Made) return
        // Made by an earlier version, which stopped after the invitations, or already deleted.
        if (!session.isReady || name !in store.names()) return close(session.id)
        val progress = try {
            val vault = open.getOrPut(session.id) { store.open(name) }
            WalletProgress.Made(vault.address(Chain.RECEIVE, 0u), vault.descriptors().receive)
        } catch (e: VaultException.InUse) {
            throw stillOpen(e)
        } catch (e: VaultException) {
            WalletProgress.Unusable(explain(e))
        }
        close(session.id)
        show(session.id, progress)
    }

    private fun vault(session: CollaborationSession): Vault = open.getOrPut(session.id) {
        val name = session.id.value
        // Others already know this phone's key, so another one can't take its place.
        if (session.self in session.devices) return@getOrPut store.open(name)
        if (name !in store.names()) return@getOrPut store.create(name)
        try {
            store.open(name)
        } catch (e: VaultException) {
            if (e !is VaultException.Unfinished && e !is VaultException.NotFound) throw e
            store.delete(name)
            store.create(name)
        }
    }

    private fun session(id: SessionId) = manager.sessions.value.find { it.id == id }

    private fun show(id: SessionId, progress: WalletProgress) = state.update { it + (id to progress) }

    private fun close(id: SessionId) {
        open.remove(id)?.close()
        sent.keys.removeAll { it.first == id }
    }

    private fun destroy(id: SessionId) {
        close(id)
        if (id.value in store.names()) store.delete(id.value)
        state.update { it - id }
    }

    private suspend fun <T> exclusive(action: suspend () -> T): T = withContext(io) { lock.withLock { action() } }

    private companion object {
        const val SETUP_ID_BYTES = 16
        val RETRY_AFTER = 3.seconds

        /** An earlier screen of the app hasn't closed it yet. That passes. */
        fun stillOpen(e: VaultException.InUse) = IOException("The wallet is still open elsewhere", e)

        fun decode(content: String): ByteArray = try {
            Base64.getDecoder().decode(content)
        } catch (_: IllegalArgumentException) {
            throw VaultException.Refused("a message can't be read")
        }

        fun fingerprint(descriptors: Descriptors) = MessageDigest.getInstance("SHA-256")
            .digest("phalanx-wallet-1\n${descriptors.receive}\n${descriptors.change}".encodeToByteArray())
            .joinToString("") { "%02x".format(it) }

        fun explain(e: VaultException) = when (e) {
            is VaultException.OldCopy -> "This phone's copy of the wallet is an old one, or its key is gone."
            is VaultException.NotFound -> "This phone's share of the wallet is missing."
            is VaultException.Closed -> "The wallet was closed after a problem."
            is VaultException.Storage -> "This phone couldn't save or read the wallet: ${e.reason}"
            is VaultException.Refused -> "Another phone sent something wrong: ${e.reason}"
            is VaultException.Invalid -> e.reason
            else -> e.message ?: e.javaClass.simpleName
        }
    }
}
