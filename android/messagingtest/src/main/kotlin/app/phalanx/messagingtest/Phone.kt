package app.phalanx.messagingtest

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.TorState
import app.phalanx.proposals.Bitcoin
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer
import app.phalanx.proposals.PaymentProblem
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.SharedPayments
import app.phalanx.proposals.SharedWallet
import app.phalanx.signer.OpenVaults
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
    val servers: List<Server> = emptyList(),
    /** The Dojo's address, short enough to recognise. */
    val dojo: String? = null,
    val payments: Map<SessionId, SharedWallet> = emptyMap(),
    /** The wallet whose coins are being looked up. */
    val looking: SessionId? = null,
    /** Payments on their way to the Dojo. */
    val sending: Set<String> = emptySet(),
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
    data object Dojo : Page
    data class Session(val id: SessionId) : Page

    /** [draft] is what was typed before. */
    data class NewPayment(val id: SessionId, val draft: Draft? = null) : Page
    data class Review(val id: SessionId, val draft: Draft, val offer: Offer) : Page
    data class Payment(val id: SessionId, val proposal: String) : Page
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
    private var payments: SharedPayments? = null
    private var bitcoin: Bitcoin? = null
    private var looking: Job? = null
    private var lookProblem: String? = null

    /** Payments that this phone has already tried to send by itself. */
    private val tried = mutableSetOf<String>()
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

    fun open(page: Page) {
        state.update { it.copy(page = page, problem = null) }
        if (page is Page.Session) lookAgain(page.id)
    }

    fun back() {
        searching?.cancel()
        state.update {
            val page = when (val page = it.page) {
                is Page.License -> Page.Licenses
                is Page.NewPayment -> Page.Session(page.id)
                is Page.Review -> Page.NewPayment(page.id, page.draft)
                is Page.Payment -> Page.Session(page.id)
                else -> if (profile == null) Page.Name else Page.Home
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

    fun findServers() {
        searching?.cancel()
        state.update { it.copy(servers = emptyList(), isSearching = true, problem = null) }
        searching = scope.launch {
            val problem = problemOf {
                network.servers().collect { server -> state.update { it.copy(servers = (it.servers + server).distinctBy(Server::dojo)) } }
            } ?: "No testnet Dojo answered.".takeIf { state.value.servers.isEmpty() }
            state.update { it.copy(isSearching = false, problem = problem) }
        }
    }

    fun useDojo(text: String) = act {
        val old = profile ?: return@act
        val pairing = when (val result = Pairing.read(text)) {
            is Pairing.Valid -> result.pairing
            is Pairing.Invalid -> return@act say(result.fault.text)
        }
        searching?.cancel()
        looking?.cancelAndJoin()
        state.update { it.copy(looking = null) }
        val new = old.copy(dojo = pairing.export())
        storage.saveProfile(new)
        // Those that the last one couldn't take.
        tried.clear()
        use(new, Page.Home)
        sendSigned()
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

    /** Like [lookUp], but without being asked, so it says nothing if there is no Dojo or no wallet yet. */
    fun lookAgain(id: SessionId) {
        if (bitcoin != null && id in state.value.payments) lookUp(id, isAsked = false)
    }

    /** Asks the Dojo for the wallet's coins. */
    fun lookUp(id: SessionId) = lookUp(id, isAsked = true)

    private fun lookUp(id: SessionId, isAsked: Boolean) {
        val bitcoin = bitcoin ?: return say("Choose a Dojo first.")
        val payments = payments ?: return
        if (state.value.looking != null) return
        state.update { it.copy(looking = id, problem = it.problem.takeUnless { isAsked }) }
        looking = scope.launch {
            try {
                val problem = problemOf {
                    network.connect()
                    payments.refresh(id, bitcoin)
                }
                // What the last look said is out of date now. Another problem stays for its owner to read.
                state.update { if (problem != null || it.problem == lookProblem) it.copy(problem = problem) else it }
                lookProblem = problem
            } finally {
                state.update { it.copy(looking = null) }
            }
        }
    }

    /** Works out the fee, for the owner to look at. */
    fun prepare(id: SessionId, draft: Draft) = act {
        val offer = payments?.offer(id, draft) ?: return@act
        state.update { it.copy(page = Page.Review(id, draft, offer)) }
    }

    /** The owner looked at [offer]. This signs it on this phone, and asks the others. */
    fun propose(id: SessionId, offer: Offer) = act {
        val proposal = payments?.propose(id, offer) ?: return@act
        state.update { it.copy(page = Page.Payment(id, proposal)) }
        startListening()
    }

    /** The owner looked at this payment. */
    fun approve(id: SessionId, proposal: String) = act { payments?.approve(id, proposal); startListening() }

    fun refuse(id: SessionId, proposal: String) = act { payments?.refuse(id, proposal); startListening() }

    fun withdraw(id: SessionId, proposal: String) = act {
        payments?.cancel(id, proposal)
        back()
        startListening()
    }

    fun forget(id: SessionId, proposal: String) = act {
        payments?.forget(id, proposal)
        back()
    }

    /** Sends a payment that everybody approved. */
    fun send(id: SessionId, proposal: String) {
        val bitcoin = bitcoin ?: return say("Choose a Dojo first.")
        val payments = payments ?: return
        if (proposal in state.value.sending) return
        tried += proposal
        state.update { it.copy(sending = it.sending + proposal, problem = null) }
        scope.launch {
            val problem = try {
                problemOf {
                    network.connect()
                    payments.send(id, proposal, bitcoin)
                }
            } finally {
                state.update { it.copy(sending = it.sending - proposal) }
            }
            if (problem == null) lookUp(id) else say(problem)
        }
    }

    /** While this phone listens. Everybody approved these, me included, so each is sent without asking again. If that fails, its page has a button. */
    private fun sendSigned() {
        if (bitcoin == null || !state.value.isListening) return
        for ((id, wallet) in state.value.payments) {
            for (payment in wallet.payments) {
                if (payment.stage == PaymentStage.SIGNED && payment.proposal.id !in tried) send(id, payment.proposal.id)
            }
        }
    }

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
        if (new.dojo != profile?.dojo) bitcoin = new.dojo?.let(network::bitcoin)
        profile = new
        val dojo = new.dojo?.let { (Pairing.read(it) as? Pairing.Valid)?.pairing?.label }
        state.update { it.copy(page = page, dojo = dojo, me = Card(new.name, person.id.value, new.relay), people = new.people, problem = null) }
        if (new.relay == null || !isMoved && manager != null) return
        watching?.cancelAndJoin()
        val transport = AshigaruSorobanTransport(person, network.http(new.relay), SorobanConfiguration(NETWORK, pollEvery))
        val manager = CollaborationManager(person.id, NETWORK, transport, storage.repository).also { this.manager = it }
        manager.open()
        val open = OpenVaults(vaults)
        val creator = WalletCreator(manager, open).also { this.creator = it }
        val payments = SharedPayments(manager, open).also { this.payments = it }
        watching = scope.launch {
            launch { creator.run() }
            launch { payments.run() }
            launch {
                payments.wallets.collect { new ->
                    state.update { it.copy(payments = new) }
                    sendSigned()
                }
            }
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
        sendSigned()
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
            lock.withLock {
                // Whatever was wrong before doesn't belong to this tap.
                state.update { it.copy(problem = null) }
                problemOf(action)
            }?.let(::say)
        }
    }

    private suspend fun problemOf(action: suspend () -> Unit): String? = try {
        action()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: DojoException) {
        e.problem.text
    } catch (e: PaymentProblem) {
        e.message
    } catch (_: IOException) {
        "This phone couldn't read or save its data. If it happens again, delete the app's storage and start over."
    }

    companion object {
        /** Part of every message, so that people on another network never meet these. */
        const val NETWORK = "testnet4"
    }
}
