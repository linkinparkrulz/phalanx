package app.phalanx.messagingtest

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.TorState
import app.phalanx.signer.VaultStore
import app.phalanx.soroban.AshigaruSorobanTransport
import app.phalanx.soroban.PayNymIdentity
import app.phalanx.soroban.SorobanConfiguration
import app.phalanx.walletcreation.WalletCreator
import app.phalanx.walletcreation.WalletProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.SecureRandom
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

data class Screen(
    val page: Page = Page.Opening,
    val me: Card? = null,
    val people: List<Card> = emptyList(),
    val sessions: List<CollaborationSession> = emptyList(),
    val wallets: Map<SessionId, WalletProgress> = emptyMap(),
    val isListening: Boolean = false,
    val tor: TorState = TorState.Off,
    val relay: TransportState = TransportState.DISCONNECTED,
    val offers: List<Offer> = emptyList(),
    val isSearching: Boolean = false,
    val problem: String? = null,
)

sealed interface Page {
    data object Opening : Page
    data object Name : Page
    data object Home : Page
    data object MyCard : Page
    data object AddPerson : Page
    data object Relay : Page
    data object NewWallet : Page
    data class Session(val id: SessionId) : Page
    data object Licenses : Page
    data class License(val index: Int) : Page
}

/** One person's app without its screens, so that a test can run three of them. */
class Phone(
    private val storage: Storage,
    private val vaults: VaultStore,
    private val network: Network,
    private val scope: CoroutineScope,
    private val pollEvery: Duration = 5.seconds,
) {
    private val state = MutableStateFlow(Screen())
    val screen = state.asStateFlow()

    private val lock = Mutex()
    private var profile: Profile? = null
    private var identity: PayNymIdentity? = null
    private var manager: CollaborationManager? = null
    private var creator: WalletCreator? = null
    private var listening: Job? = null
    private var watching: Job? = null
    private var searching: Job? = null

    init {
        scope.launch { network.tor.collect { new -> state.update { it.copy(tor = new) } } }
        act {
            val saved = storage.loadProfile()
            if (saved == null) state.update { it.copy(page = Page.Name) } else use(saved, Page.Home)
        }
    }

    fun open(page: Page) = state.update { it.copy(page = page, problem = null) }

    fun back() {
        searching?.cancel()
        state.update {
            val page = when {
                it.page is Page.License -> Page.Licenses
                profile == null -> Page.Name
                else -> Page.Home
            }
            it.copy(page = page, isSearching = false, problem = null)
        }
    }

    fun chooseName(text: String) = act {
        val name = text.trim()
        if (!WalletTerms.isNameValid(name)) return@act say("Choose a name of at most ${WalletTerms.MAX_NAME_LENGTH} characters.")
        if (profile != null) return@act
        val new = Profile(ByteArray(32).also(SecureRandom()::nextBytes).toHexString(), name)
        storage.saveProfile(new)
        use(new, Page.Home)
    }

    fun addPerson(text: String) = act {
        val old = profile ?: return@act
        val card = withContext(Dispatchers.Default) { Card.read(text) }
            ?: return@act say("This isn't a complete test card. Copy the whole text that the other phone shares.")
        if (card.code == state.value.me?.code) return@act say("This is your own card.")
        // The first card also says where to meet.
        val new = old.copy(people = old.people.filter { it.code != card.code } + card, relay = old.relay ?: card.relay)
        storage.saveProfile(new)
        use(new, Page.Home)
    }

    fun useRelay(text: String) = act {
        val old = profile ?: return@act
        val address = SorobanRelay.address(text) ?: return@act say("This isn't the onion address of a Soroban.")
        val new = SorobanRelay.text(address)
        if (new != old.relay && state.value.sessions.any { !it.state.isOver }) {
            return@act say("The people in your open sessions look for messages on the current Soroban. Finish or cancel those first.")
        }
        searching?.cancel()
        storage.saveProfile(old.copy(relay = new))
        use(old.copy(relay = new), Page.Home)
    }

    fun findRelays() {
        searching?.cancel()
        state.update { it.copy(offers = emptyList(), isSearching = true, problem = null) }
        searching = scope.launch {
            val problem = problemOf {
                network.offers().collect { offer -> state.update { it.copy(offers = (it.offers + offer).distinctBy(Offer::address)) } }
            } ?: "No testnet Dojo with a working Soroban answered.".takeIf { state.value.offers.isEmpty() }
            state.update { it.copy(isSearching = false, problem = problem) }
        }
    }

    fun listen(on: Boolean) = act { if (on) startListening() else stopListening() }

    fun createWallet(name: String, threshold: Int, people: List<String>) = act {
        val manager = manager ?: return@act say("Choose a Soroban first.")
        val id = try {
            manager.invite(name.trim(), threshold, people.map(::ParticipantId))
        } catch (_: IllegalArgumentException) {
            return@act say("Check the wallet's name and people.")
        }
        state.update { it.copy(page = Page.Session(id)) }
        startListening()
    }

    fun accept(id: SessionId) = act { manager?.accept(id); startListening() }

    fun decline(id: SessionId) = act { manager?.decline(id); startListening() }

    fun cancel(id: SessionId) = act { manager?.cancel(id); startListening() }

    /** The owner compared [code] with the others, outside the app. */
    fun confirmCode(id: SessionId, code: String) = act { creator?.confirmCode(id, code); startListening() }

    fun codeIsDifferent(id: SessionId) = act { creator?.codeIsDifferent(id); startListening() }

    /** With this phone's share of the wallet, if there is one. */
    fun delete(id: SessionId) = act {
        creator?.delete(id)
        back()
    }

    private suspend fun use(new: Profile, page: Page) {
        val isMoved = new.relay != profile?.relay
        val person = identity ?: withContext(Dispatchers.Default) { PayNymIdentity(new.entropy.hexToByteArray()) }.also { identity = it }
        val wasListening = listening != null
        if (isMoved) stopListening()
        profile = new
        state.update { it.copy(page = page, me = Card(new.name, person.id.value, new.relay), people = new.people, problem = null) }
        if (new.relay == null || !isMoved && manager != null) return
        watching?.cancelAndJoin()
        val transport = AshigaruSorobanTransport(person, network.http(new.relay), SorobanConfiguration(NETWORK, pollEvery))
        val manager = CollaborationManager(person.id, NETWORK, transport, storage.repository).also { this.manager = it }
        manager.open()
        val creator = WalletCreator(manager, vaults).also { this.creator = it }
        watching = scope.launch {
            launch { creator.run() }
            launch { creator.wallets.collect { new -> state.update { it.copy(wallets = new) } } }
            launch { transport.connectionState.collect { new -> state.update { it.copy(relay = new) } } }
            manager.sessions.collect { new -> state.update { it.copy(sessions = new) } }
        }
        if (wasListening) startListening()
    }

    private fun startListening() {
        val manager = manager ?: return say("Choose a Soroban first.")
        if (listening != null) return
        state.update { it.copy(isListening = true) }
        listening = scope.launch {
            val problem = problemOf {
                network.connect()
                manager.run()
            }
            listening = null
            state.update { it.copy(isListening = false, problem = problem) }
        }
    }

    private suspend fun stopListening() {
        listening?.cancelAndJoin()
        listening = null
        state.update { it.copy(isListening = false) }
    }

    private fun say(problem: String) = state.update { it.copy(problem = problem) }

    /** One at a time, in the order of the taps. */
    private fun act(action: suspend () -> Unit) {
        scope.launch {
            lock.withLock { problemOf(action) }?.let(::say)
        }
    }

    private suspend fun problemOf(action: suspend () -> Unit): String? = try {
        action()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: DojoException) {
        e.problem.text
    } catch (_: IOException) {
        "This phone couldn't read or save its data. If it happens again, delete the app's storage and start over."
    }

    companion object {
        /** Part of every message, so that people on another network never meet these. */
        const val NETWORK = "testnet4"
    }
}
