package app.phalanx.phone

import app.phalanx.backup.BackupFile
import app.phalanx.backup.BackupProblem
import app.phalanx.backup.WalletBackups
import app.phalanx.backup.phones
import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.Snapshot
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.FoundPayNym
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.PayNym
import app.phalanx.dojo.PayNymProfile
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.TorState
import app.phalanx.proposals.Bitcoin
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer
import app.phalanx.proposals.PaymentProblem
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.Reach
import app.phalanx.proposals.SharedPayments
import app.phalanx.proposals.SharedWallet
import app.phalanx.signer.BackupLock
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.security.SecureRandom
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class Screen(
    val page: Page = Page.Opening,
    val me: Card? = null,
    /** Those that I added on this phone. */
    val people: List<Card> = emptyList(),
    /** Those that my PayNym follows in public. */
    val follows: List<Card> = emptyList(),
    val sessions: List<CollaborationSession> = emptyList(),
    val wallets: Map<SessionId, WalletProgress> = emptyMap(),
    /** Or trying to: then [listeningProblem] says why it doesn't work yet. */
    val isListening: Boolean = false,
    val listeningProblem: String? = null,
    val tor: TorState = TorState.Off,
    /** Of each Soroban in use, by address. */
    val connections: Map<String, TransportState> = emptyMap(),
    val isRelayBorrowed: Boolean = false,
    /** See [Profile.inboxes]. */
    val inboxes: List<String> = emptyList(),
    /** See [Profile.meeting]. */
    val meeting: String? = null,
    val servers: List<Server> = emptyList(),
    /** The Dojo's address, short enough to recognise. */
    val dojo: String? = null,
    val payments: Map<SessionId, SharedWallet> = emptyMap(),
    /** The wallet whose coins are being looked up. */
    val looking: SessionId? = null,
    /** Payments on their way to the Dojo. */
    val sending: Set<String> = emptySet(),
    val isSearching: Boolean = false,
    /** Trying the Dojo that was chosen, and looking for a Soroban if it has none. */
    val isConnecting: Boolean = false,
    val problem: String? = null,
    /** Encrypting a backup, or opening one. */
    val isWorking: Boolean = false,
    /** A finished backup that still has to be saved to a file. */
    val newBackup: String? = null,
    /** A backup file whose password is still needed. */
    val chosenBackup: String? = null,
    val hasBackupPassword: Boolean = false,
    val savedAt: Long? = null,
    /** See [Profile.saved]. */
    val saved: Map<String, String> = emptyMap(),
    /** What the PayNym directory says about people, by payment code. Missing while it hasn't been asked. */
    val payNyms: Map<String, PayNymProfile> = emptyMap(),
    /** Waiting for the PayNym directory, to claim mine or to find somebody. */
    val isAsking: Boolean = false,
    /** Where back leads, the nearest last. */
    val behind: List<Page> = emptyList(),
) {
    /** Everyone I can invite. What I added says more than the directory. */
    val contacts get() = (people + follows).distinctBy { it.code }

    /** Finished wallets that the last backup doesn't hold, or knows with somebody's old phone. */
    val unsaved get() = sessions.filter { it.canPay && saved[it.id.value] != it.phones() }

    /** Whom my invitations haven't reached, and whose Soroban I don't know. */
    val sought get() = sessions.flatMap { session ->
        session.unreached.filter { person -> people.find { it.code == person.value }?.relay == null }.map { session.id to it }
    }.toSet()

    /** Until then there is only one thing to do: connect to a Dojo. */
    val isSetUp get() = me?.relay != null

    /** What takes time now: connecting to Tor if that isn't done, and otherwise [then]. */
    fun waiting(then: String) = (tor as? TorState.Starting)?.let { "Connecting to Tor, ${it.percent}%" } ?: then

    /** Opens [new] on top of this page. */
    internal fun to(new: Page) = when {
        new == page -> this
        new == Page.Home -> copy(page = new, behind = emptyList())
        new.isTop -> copy(page = new, behind = listOf(Page.Home))
        else -> copy(page = new, behind = behind + page)
    }

    /** Takes [pages] off the top, and shows what was under them, or else [first]. */
    internal fun without(first: Page, pages: (Page) -> Boolean) = (behind + page).dropLastWhile(pages).let { copy(page = it.lastOrNull() ?: first, behind = it.dropLast(1)) }
}

/** What is on screen. An app can add pages of its own to these. */
interface Page {
    /** In an app's menu, so nothing but the first page is ever behind it. */
    val isTop: Boolean get() = false

    /** Where something is chosen or added. Once that worked, back doesn't lead here. */
    val isStep: Boolean get() = false

    /** Goes away together with a wallet. */
    interface OfWallet : Page {
        val id: SessionId
    }

    data object Opening : Page
    data object Name : Page
    data object Home : Page
    data object MyCard : Page
    data object AddPerson : Page {
        override val isStep get() = true
    }

    /** Someone from the PayNym directory, to look at before adding them. */
    data class Found(val card: Card) : Page {
        override val isStep get() = true
    }
    data object PayNym : Page

    /** One of my contacts. */
    data class Person(val card: Card) : Page

    /** To choose a Soroban for my card and new wallets, or for a finished [wallet]. */
    data class Relay(val wallet: SessionId? = null) : Page {
        override val isStep get() = true
    }
    data object NewWallet : Page {
        override val isStep get() = true
    }
    data object Dojo : Page {
        override val isStep get() = true
    }
    data class Session(override val id: SessionId) : OfWallet

    /** [draft] is what was typed before. */
    data class NewPayment(override val id: SessionId, val draft: Draft? = null) : OfWallet {
        override val isStep get() = true
    }

    data class Review(override val id: SessionId, val offer: Offer) : OfWallet {
        override val isStep get() = true
    }

    data class Payment(override val id: SessionId, val proposal: String) : OfWallet
    data object Backup : Page
    data object Restore : Page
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
    /** After the first failure to connect. It then waits longer each time. */
    private val retryAfter: Duration = 5.seconds,
    /** Which app a backup says that it is from. */
    private val app: String = "messagingtest",
) {
    private val state = MutableStateFlow(Screen())
    val screen = state.asStateFlow()

    private val lock = Mutex()
    private var profile: Profile? = null
    private var identity: PayNymIdentity? = null
    private var transport: AshigaruSorobanTransport? = null
    private var manager: CollaborationManager? = null
    private var creator: WalletCreator? = null
    private var backups: WalletBackups? = null

    /** What the profile becomes once [Screen.newBackup] is saved. */
    private var backedUp: ((Profile) -> Profile)? = null
    private var payments: SharedPayments? = null
    private var bitcoin: Bitcoin? = null
    private var looking: Job? = null
    private var lookProblem: String? = null

    /** Payments that this phone has already tried to send by itself. */
    private val tried = mutableSetOf<String>()
    private var listening: Job? = null
    private var searching: Job? = null
    private var connecting: Job? = null
    private var asking: Job? = null

    /** People about whom the directory has answered everything since the app was opened. */
    private val asked = mutableSetOf<String>()
    private val saving = Mutex()

    /** Whether the directory has said whom I follow since the app was opened. */
    private val hasFollows = MutableStateFlow(false)
    private val following = Mutex()

    init {
        scope.launch { network.tor.collect { new -> state.update { it.copy(tor = new) } } }
        act {
            val saved = storage.loadProfile()
            if (saved == null) state.update { it.copy(page = Page.Name) } else use(saved)
        }
    }

    fun open(page: Page) {
        state.update { it.to(page).copy(problem = null) }
        if (page is Page.Session) lookAgain(page.id)
    }

    fun back() {
        searching?.cancel()
        connecting?.cancel()
        asking?.cancel()
        state.update {
            it.copy(page = it.behind.lastOrNull() ?: firstPage(), behind = it.behind.dropLast(1), isSearching = false, isConnecting = false, isAsking = false, problem = null, newBackup = null, chosenBackup = null)
        }
    }

    /** Leaves the pages where something was chosen or added. */
    private fun Screen.done() = without(firstPage()) { it.isStep }

    private fun firstPage() = profile.let { if (it == null) Page.Name else if (it.relay == null) Page.Dojo else Page.Home }

    fun chooseName(text: String) = act {
        val name = text.trim()
        if (!WalletTerms.isNameValid(name)) return@act say("Choose a name of at most ${WalletTerms.MAX_NAME_LENGTH} characters.")
        if (name.startsWith("+")) return@act say("Only names from the PayNym directory start with a plus. You can claim yours later.")
        if (profile != null) return@act
        // From a restore that was cut short. Nobody could use it without a profile.
        storage.repository.save(Snapshot())
        val new = Profile(ByteArray(32).also(SecureRandom()::nextBytes).toHexString(), name)
        storage.saveProfile(new)
        use(new)
    }

    /** From the card that they shared, or else from the PayNym directory by their name there or their payment code. */
    fun addPerson(text: String) = act {
        val card = withContext(Dispatchers.Default) { Card.read(text) }
        val name = text.trim()
        when {
            card != null -> add(card)
            PayNym.isName(name) || PayNymIdentity.isPaymentCode(name) -> find(name)
            else -> say("This is neither a complete test card nor a PayNym. Copy the whole text that the other phone shares, or write a PayNym's name with its plus, like +name.")
        }
    }

    /** The owner looked at this person from the directory. */
    fun addFound(found: Card) = act {
        // A card that they shared says more than the directory.
        add(profile?.people?.find { it.code == found.code } ?: found)
    }

    private suspend fun add(card: Card) {
        val old = profile ?: return
        if (card.code == state.value.me?.code) return say("This is your own payment code.")
        // They may have claimed one since.
        if (state.value.payNyms[card.code]?.name == null) asked -= card.code
        // Back to where they are needed, which can be the choice of people for a new wallet.
        change(old.copy(people = old.people.filter { it.code != card.code } + card)) { it == Page.AddPerson || it is Page.Found }
    }

    private fun find(text: String) = ask {
        val isCode = PayNymIdentity.isPaymentCode(text)
        val found = if (isCode) null else network.search(text)
        if (!isCode && (found == null || !PayNymIdentity.isPaymentCode(found.code))) throw PaymentProblem("Nobody has claimed a PayNym called $text.")
        val code = found?.code ?: text
        val profile = network.payNym(code)
        keep(code, profile)
        val name = found?.name ?: profile.name ?: "${code.take(8)}…${code.takeLast(4)}"
        state.update { it.to(Page.Found(Card(name.take(WalletTerms.MAX_NAME_LENGTH), code))) }
    }

    /** Lists my payment code in the public directory. Its owner agreed to that. */
    fun claimPayNym() = ask {
        val person = identity ?: return@ask
        val code = person.id.value
        // If this is cut short, it may have been claimed all the same.
        asked -= code
        val name = network.claim(code, person::signToken)
        keep(code, PayNymProfile(name, state.value.payNyms[code]?.picture, isComplete = false))
        // The directory may have a picture only now.
        keep(code, network.payNym(code).let { PayNymProfile(it.name ?: name, it.picture ?: state.value.payNyms[code]?.picture, it.isComplete) })
    }

    /** In public. Its owner agreed to that. */
    fun follow(code: String, isOn: Boolean) = ask {
        val person = identity ?: return@ask
        if (code == person.id.value) throw PaymentProblem("This is your own PayNym.")
        // If this is cut short, it may have worked all the same.
        var isDone = false
        try {
            following.withLock { keepFollows(network.follow(person.id.value, code, isOn, person::signToken)) }
            isDone = true
        } finally {
            hasFollows.value = isDone
        }
    }

    private suspend fun keepFollows(found: List<FoundPayNym>) = lock.withLock {
        val follows = found.filter { PayNymIdentity.isPaymentCode(it.code) }.map { Card(it.name.take(WalletTerms.MAX_NAME_LENGTH), it.code) }
        val new = profile?.copy(follows = follows) ?: return@withLock
        storage.saveProfile(new)
        profile = new
        state.update { it.with(new) }
    }

    /** Asks once whom I follow, as soon as I have a PayNym and Tor is connected. */
    private suspend fun findFollows() {
        var wait = retryAfter
        while (true) {
            val code = combine(state, hasFollows) { screen, isKnown ->
                screen.me?.code.takeIf { !isKnown && screen.tor is TorState.On && screen.payNyms[it]?.name != null }
            }.filterNotNull().first()
            following.withLock {
                if (!hasFollows.value) problemOf {
                    keepFollows(network.follows(code))
                    hasFollows.value = true
                }
            }
            if (hasFollows.value) {
                wait = retryAfter
            } else {
                delay(wait)
                wait = minOf(wait * 2, 10.minutes)
            }
        }
    }

    /**
     * A PayNym doesn't say which Soroban its owner uses. So an invitation for someone without a card is left at every one
     * on Dojo Bay, and every phone makes sure that it looks at one of those.
     */
    private suspend fun meetPeople() {
        var listed = emptySet<String>()
        /** My own Soroban, as it was when Dojo Bay last answered. */
        var checked: String? = null
        var wait = retryAfter
        while (true) {
            state.first { it.isListening && it.tor is TorState.On && (it.sought.isNotEmpty() || it.me?.relay != checked || !it.isFindable(listed)) }
            val before = state.value
            leaveInvitations(listed)
            val found = mutableSetOf<String>()
            val problem = problemOf {
                network.relays().collect {
                    found += it
                    leaveInvitations(found)
                }
            }
            listed = if (problem == null && found.isNotEmpty()) found else listed + found
            problemOf { chooseMeeting(listed) }
            if (found.isNotEmpty()) checked = before.me?.relay
            // Others' Sorobans come and go, so it asks again as long as someone hasn't been reached.
            val pause = if (found.isEmpty()) wait else LOOK_AGAIN_AFTER
            wait = if (found.isEmpty()) minOf(wait * 2, 10.minutes) else retryAfter
            withTimeoutOrNull(pause) { state.first { (it.sought - before.sought).isNotEmpty() || it.me?.relay != before.me?.relay } }
        }
    }

    private suspend fun leaveInvitations(relays: Set<String>) {
        if (relays.isNotEmpty()) for ((session, person) in state.value.sought) problemOf { manager?.leaveAt(session, person, relays) }
    }

    /** Whether someone who leaves an invitation at all of [listed] reaches me. */
    private fun Screen.isFindable(listed: Set<String>) = inboxes.any { it in listed && connections[it] != TransportState.ERROR }

    private suspend fun chooseMeeting(listed: Set<String>) = lock.withLock {
        val old = profile ?: return@withLock
        val good = listed.filter { state.value.connections[it] != TransportState.ERROR }
        if (good.isEmpty()) return@withLock
        val new = old.copy(meeting = if ((old.earlierRelays + old.relay).any { it in good }) null else old.meeting?.takeIf { it in good } ?: good.random())
        if (new == old) return@withLock
        storage.saveProfile(new)
        profile = new
        transport?.lookAt(new.inboxes)
        state.update { it.with(new) }
    }

    /** One question to the directory at a time. Going back ends it. */
    private fun ask(question: suspend () -> Unit) {
        if (state.value.isAsking) return
        state.update { it.copy(isAsking = true, problem = null) }
        asking = scope.launch {
            val problem = problemOf(question)
            state.update { it.copy(isAsking = false, problem = problem) }
        }
    }

    private suspend fun keep(code: String, new: PayNymProfile) {
        if (new.isComplete) asked += code else asked -= code
        val old = state.value.payNyms[code]
        // What was known before stays if the directory didn't answer this time.
        val best = if (new.isComplete) new else PayNymProfile(new.name ?: old?.name, new.picture ?: old?.picture, isComplete = false)
        state.update { it.copy(payNyms = it.payNyms + (code to best)) }
        saving.withLock {
            val all = state.value
            val people = all.known()
            storage.savePayNyms(all.payNyms.filter { (code, one) -> code in people && (one.name != null || one.picture != null) })
        }
    }

    /** Everyone whose name and picture the screens show. */
    private fun Screen.known() = (listOfNotNull(me?.code) + people.map { it.code } + sessions.flatMap { session -> session.terms.participants.map { it.value } } + follows.take(MAX_FOLLOWED_PICTURES).map { it.code }).toSet()

    private fun Screen.missing() = if (tor !is TorState.On) emptySet() else (known() - asked).filterTo(mutableSetOf()) { code ->
        payNyms[code].let { it?.name == null || it.picture == null }
    }

    /** Asks about everyone once, while Tor is connected anyway. Someone without a claimed name comes up again when the app is next opened. */
    private suspend fun findPayNyms() {
        var wait = retryAfter
        while (true) {
            val codes = state.map { it.missing() }.first { it.isNotEmpty() }
            for (code in codes) problemOf { keep(code, network.payNym(code)) }
            if (asked.containsAll(codes)) {
                wait = retryAfter
            } else {
                // The directory or Tor has a problem. Somebody new is worth another try before that.
                withTimeoutOrNull(wait) { state.first { screen -> (screen.missing() - codes).isNotEmpty() } }
                wait = minOf(wait * 2, 10.minutes)
            }
        }
    }

    fun useRelay(text: String) = act {
        val old = profile ?: return@act
        val address = SorobanRelay.address(text)?.let(SorobanRelay::text) ?: return@act say("This isn't the onion address of a Soroban.")
        val wallet = (state.value.page as? Page.Relay)?.wallet
        searching?.cancel()
        if (wallet == null) return@act change(old.lookingAt(address, isBorrowed = state.value.servers.find { it.dojo == old.dojo }?.relay != address))
        manager?.move(wallet, address)
        state.update { it.done().copy(isSearching = false) }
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

    /** Connects to one Dojo for everything. If it shares no Soroban, the messages go through somebody else's. */
    fun useDojo(text: String) {
        val pairing = when (val result = Pairing.read(text)) {
            is Pairing.Valid -> result.pairing.export()
            is Pairing.Invalid -> return say(result.fault.text)
        }
        connecting?.cancel()
        state.update { it.copy(isConnecting = true, problem = null) }
        connecting = scope.launch {
            val problem = problemOf {
                val server = state.value.servers.find { it.dojo == pairing } ?: network.look(pairing)
                if (!server.findsCoins && server.relay == null) throw PaymentProblem("This Dojo can't find coins right now, and shares no Soroban. Choose another one, or try again later.")
                val relay = server.relay ?: profile?.relay ?: anyRelay()
                lock.withLock {
                    val old = profile ?: return@withLock
                    searching?.cancel()
                    looking?.cancelAndJoin()
                    state.update { it.copy(looking = null, isSearching = false) }
                    // Those that the last one couldn't take.
                    tried.clear()
                    val new = old.copy(dojo = pairing)
                    change(if (relay == null) new else new.lookingAt(relay, isBorrowed = server.relay == null))
                    if (relay == null) {
                        state.update { it.to(Page.Relay()) }
                        throw PaymentProblem("This Dojo works, but it shares no Soroban, and no other testnet Dojo's Soroban answers. Try again later, or paste the address of one.")
                    }
                    sendSigned()
                }
            }
            state.update { it.copy(isConnecting = false, problem = problem) }
        }
    }

    /** The first Soroban that answers, from any testnet Dojo. */
    private suspend fun anyRelay(): String? {
        fun Screen.relay() = servers.firstNotNullOfOrNull { it.relay }
        if (!state.value.isSearching && state.value.relay() == null) findServers()
        return state.first { it.relay() != null || !it.isSearching }.relay()
    }

    fun listen(on: Boolean) = act {
        val new = profile?.copy(isListeningOff = !on) ?: return@act
        storage.saveProfile(new)
        profile = new
        if (on) startListening() else stopListening()
    }

    fun createWallet(name: String, threshold: Int, people: List<String>) = act {
        val manager = manager ?: return@act
        val relay = profile?.relay ?: return@act say("Choose a Dojo first.")
        val inboxes = state.value.people.mapNotNull { person -> person.relay?.let { ParticipantId(person.code) to it } }.toMap()
        val id = try {
            manager.invite(name.trim(), threshold, people.map(::ParticipantId), relay = relay, inboxes = inboxes)
        } catch (_: IllegalArgumentException) {
            return@act say("Check the wallet's name and people.")
        }
        state.update { it.done().to(Page.Session(id)) }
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
                    payments.refresh(id, bitcoin, profile?.reach(id) ?: Reach())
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
        // Back leads to what was typed.
        state.update { it.done().to(Page.NewPayment(id, draft)).to(Page.Review(id, offer)) }
    }

    /** The owner looked at [offer]. This signs it on this phone, and asks the others. */
    fun propose(id: SessionId, offer: Offer) = act {
        val proposal = payments?.propose(id, offer) ?: return@act
        state.update { it.done().to(Page.Payment(id, proposal)) }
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
        state.update { it.without(firstPage()) { page -> page is Page.OfWallet && page.id == id } }
    }

    /** The owner compared [code] with that person by voice. */
    fun acceptPhone(id: SessionId, person: String, code: String) = act { payments?.acceptPhone(id, ParticipantId(person), code); startListening() }

    /** Encrypts everything that is worth keeping. [password] is only needed the first time, or to change it. */
    fun makeBackup(password: String? = null) = working {
        val old = profile ?: return@working
        val backups = backups ?: return@working
        val sessions = state.value.sessions.filter { it.canPay }
        val now = System.currentTimeMillis()
        val contents = BackupContents(
            now, app, NETWORK, BackupContents.Identity(old.name, old.entropy), old.people, old.dojo, old.relay, old.earlierRelays, old.isRelayBorrowed,
            sessions.map { backups.make(it, old.reach(it.id)) },
        )
        val lock = if (password == null) old.lock!!.run { BackupLock(publicKey, lockedKey) } else withContext(Dispatchers.Default) { BackupFile.lock(password) }
        val file = BackupFile.write(lock, contents.write())
        val saved = sessions.associate { it.id.value to it.phones() }
        backedUp = { it.copy(lock = Profile.Lock(lock.publicKey, lock.lockedKey), savedAt = now, saved = saved) }
        state.update { it.copy(newBackup = file) }
    }

    /** [isSaved] once the file was written and read back. */
    fun backupSaved(isSaved: Boolean) = act {
        if (!isSaved) return@act say("The backup wasn't saved. Try again, or choose another place.")
        val new = backedUp?.invoke(profile ?: return@act) ?: return@act
        storage.saveProfile(new)
        profile = new
        backedUp = null
        state.update { it.copy(newBackup = null).with(new) }
    }

    /** The text of a file, or null if it couldn't be read. */
    fun chooseBackup(text: String?) = act {
        BackupFile.check(text ?: return@act say("This file can't be read."))
        state.update { it.copy(chosenBackup = text) }
    }

    fun noFiles() = say("This phone has no app that can choose files.")

    /** Starts this app where the backup left off, with a new key for each wallet. Only before there is anything in it. */
    fun restore(password: String) = working {
        val text = state.value.chosenBackup ?: return@working
        if (profile != null) return@working
        val opened = withContext(Dispatchers.Default) { BackupFile.open(text, password) }
        val contents = BackupContents.read(opened.contents)
        if (contents.network != NETWORK) throw BackupProblem("This backup is for another network.")
        val person = withContext(Dispatchers.Default) {
            try {
                PayNymIdentity(contents.identity.entropy.hexToByteArray())
            } catch (_: IllegalArgumentException) {
                throw BackupProblem("The identity in this backup is damaged.")
            }
        }
        val open = OpenVaults(vaults)
        val restored = try {
            WalletBackups(open).restore(contents.wallets, person.id, NETWORK, System.currentTimeMillis())
        } finally {
            open.closeAll()
        }
        // The profile comes last. Without it, the app starts from the beginning.
        storage.repository.save(restored)
        val new = Profile(
            contents.identity.entropy, contents.identity.name, contents.relay, contents.earlierRelays, isRelayBorrowed = contents.isRelayBorrowed, people = contents.people, dojo = contents.dojo,
            lock = Profile.Lock(opened.lock.publicKey, opened.lock.lockedKey), savedAt = contents.created,
            saved = restored.sessions.associate { it.id.value to it.phones() },
            reached = contents.wallets.associate { it.session.value to Profile.Reached(it.nextReceive, it.nextChange) },
        )
        storage.saveProfile(new)
        state.update { it.copy(chosenBackup = null) }
        use(new)
    }

    private fun Screen.with(new: Profile) = copy(inboxes = new.inboxes, meeting = new.meeting, follows = new.follows, hasBackupPassword = new.lock != null, savedAt = new.savedAt, saved = new.saved)

    /** Remembers how far each wallet's addresses are in use. It only ever grows. */
    private fun remember(wallets: Map<SessionId, SharedWallet>) {
        fun Profile.grown() = copy(
            reached = reached + wallets.mapNotNull { (id, wallet) ->
                wallet.coins?.let { id.value to Profile.Reached(maxOf(it.nextReceive, reach(id).receive).toInt(), maxOf(it.nextChange, reach(id).change).toInt()) }
            },
        )
        if (profile?.let { it.grown() == it } != false) return
        scope.launch {
            lock.withLock {
                val new = profile?.grown() ?: return@withLock
                // If it can't be saved, the next look at the coins tries again.
                problemOf {
                    storage.saveProfile(new)
                    profile = new
                }
            }
        }
    }

    /** Like [act], for what takes a few seconds. */
    private fun working(action: suspend () -> Unit) {
        if (state.value.isWorking) return
        state.update { it.copy(isWorking = true) }
        act {
            try {
                action()
            } finally {
                state.update { it.copy(isWorking = false) }
            }
        }
    }

    /** Then leaves the pages where [isDone]. */
    private suspend fun change(new: Profile, isDone: (Page) -> Boolean = Page::isStep) {
        // If that failed when the app opened, the wallets' relay has to be written down before it changes here.
        manager?.open(profile?.relay)
        storage.saveProfile(new)
        show(new) { it.without(firstPage(), isDone) }
        if (new.relay != null && !new.isListeningOff) startListening()
    }

    private fun show(new: Profile, turn: (Screen) -> Screen) {
        if (new.dojo != profile?.dojo) bitcoin = new.dojo?.let(network::bitcoin)
        profile = new
        transport?.lookAt(new.inboxes)
        val dojo = new.dojo?.let { (Pairing.read(it) as? Pairing.Valid)?.pairing?.label }
        val card = Card(new.name, identity!!.id.value, new.relay)
        state.update { turn(it).copy(dojo = dojo, me = card, isRelayBorrowed = new.isRelayBorrowed, people = new.people, problem = null).with(new) }
    }

    /** Opens everything that belongs to the person. The wallets don't depend on which Dojo or Soroban is chosen. */
    private suspend fun use(new: Profile) {
        val person = withContext(Dispatchers.Default) { PayNymIdentity(new.entropy.hexToByteArray()) }.also { identity = it }
        val transport = AshigaruSorobanTransport(person, network::http, SorobanConfiguration(NETWORK, pollEvery)).also { this.transport = it }
        val manager = CollaborationManager(person.id, NETWORK, transport, storage.repository).also { this.manager = it }
        show(new) { it.copy(page = firstPage(), behind = emptyList()) }
        val open = OpenVaults(vaults)
        backups = WalletBackups(open)
        val creator = WalletCreator(manager, open).also { this.creator = it }
        val payments = SharedPayments(manager, open).also { this.payments = it }
        state.update { it.copy(payNyms = storage.loadPayNyms() + it.payNyms) }
        scope.launch {
            launch { findPayNyms() }
            launch { findFollows() }
            launch { meetPeople() }
            launch { creator.run() }
            launch { payments.run() }
            launch {
                payments.wallets.collect { new ->
                    state.update { it.copy(payments = new) }
                    remember(new)
                    sendSigned()
                }
            }
            launch { creator.wallets.collect { new -> state.update { it.copy(wallets = new) } } }
            launch { transport.connections.collect { new -> state.update { it.copy(connections = new) } } }
            manager.sessions.collect { new -> state.update { it.copy(sessions = new) } }
        }
        manager.open(new.relay)
        if (new.relay != null && !new.isListeningOff) startListening()
    }

    private fun startListening() {
        val manager = manager ?: return
        if (profile?.relay == null) return say("Choose a Dojo first.")
        if (listening != null) return
        state.update { it.copy(isListening = true) }
        sendSigned()
        listening = scope.launch {
            var pause = retryAfter
            while (true) {
                val problem = problemOf {
                    network.connect()
                    state.update { it.copy(listeningProblem = null) }
                    pause = retryAfter
                    manager.run()
                }
                state.update { it.copy(listeningProblem = problem) }
                delay(pause)
                pause = minOf(pause * 2, 1.minutes)
            }
        }
    }

    private suspend fun stopListening() {
        listening?.cancelAndJoin()
        listening = null
        state.update { it.copy(isListening = false, listeningProblem = null) }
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
    } catch (e: BackupProblem) {
        e.message
    } catch (_: IOException) {
        "This phone couldn't read or save its data. If it happens again, delete the app's storage and start over."
    }

    companion object {
        /** Part of every message, so that people on another network never meet these. */
        const val NETWORK = "testnet4"

        /** Each is a picture that is asked for and kept. The rest have an outline until they are in a wallet. */
        private const val MAX_FOLLOWED_PICTURES = 50

        private val LOOK_AGAIN_AFTER = 5.minutes
    }
}
