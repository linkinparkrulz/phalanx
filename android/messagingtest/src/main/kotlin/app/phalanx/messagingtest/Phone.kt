package app.phalanx.messagingtest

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
import app.phalanx.dojo.Pairing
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.SecureRandom
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

data class Screen(
    val page: Page = Page.Opening,
    val me: Card? = null,
    val people: List<Card> = emptyList(),
    val sessions: List<CollaborationSession> = emptyList(),
    val wallets: Map<SessionId, WalletProgress> = emptyMap(),
    /** Or trying to: then [listeningProblem] says why it doesn't work yet. */
    val isListening: Boolean = false,
    val listeningProblem: String? = null,
    val tor: TorState = TorState.Off,
    /** Of each Soroban in use, by address. */
    val connections: Map<String, TransportState> = emptyMap(),
    val isRelayBorrowed: Boolean = false,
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
) {
    /** Finished wallets that the last backup doesn't hold, or knows with somebody's old phone. */
    val unsaved get() = sessions.filter { it.canPay && saved[it.id.value] != it.phones() }


    /** Until then there is only one thing to do: connect to a Dojo. */
    val isSetUp get() = me?.relay != null
}

sealed interface Page {
    data object Opening : Page
    data object Name : Page
    data object Home : Page
    data object MyCard : Page
    data object AddPerson : Page

    /** To choose a Soroban for my card and new wallets, or for a finished [wallet]. */
    data class Relay(val wallet: SessionId? = null) : Page
    data object NewWallet : Page
    data object Dojo : Page
    data class Session(val id: SessionId) : Page

    /** [draft] is what was typed before. */
    data class NewPayment(val id: SessionId, val draft: Draft? = null) : Page
    data class Review(val id: SessionId, val draft: Draft, val offer: Offer) : Page
    data class Payment(val id: SessionId, val proposal: String) : Page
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

    init {
        scope.launch { network.tor.collect { new -> state.update { it.copy(tor = new) } } }
        act {
            val saved = storage.loadProfile()
            if (saved == null) state.update { it.copy(page = Page.Name) } else use(saved)
        }
    }

    fun open(page: Page) {
        state.update { it.copy(page = page, problem = null) }
        if (page is Page.Session) lookAgain(page.id)
    }

    fun back() {
        searching?.cancel()
        connecting?.cancel()
        state.update {
            val page = when (val page = it.page) {
                is Page.License -> Page.Licenses
                is Page.NewPayment -> Page.Session(page.id)
                is Page.Review -> Page.NewPayment(page.id, page.draft)
                is Page.Payment -> Page.Session(page.id)
                is Page.Relay -> page.wallet?.let(Page::Session) ?: firstPage()
                else -> firstPage()
            }
            it.copy(page = page, isSearching = false, isConnecting = false, problem = null, newBackup = null, chosenBackup = null)
        }
    }

    private fun firstPage() = profile.let { if (it == null) Page.Name else if (it.relay == null) Page.Dojo else Page.Home }

    fun chooseName(text: String) = act {
        val name = text.trim()
        if (!WalletTerms.isNameValid(name)) return@act say("Choose a name of at most ${WalletTerms.MAX_NAME_LENGTH} characters.")
        if (profile != null) return@act
        // From a restore that was cut short. Nobody could use it without a profile.
        storage.repository.save(Snapshot())
        val new = Profile(ByteArray(32).also(SecureRandom()::nextBytes).toHexString(), name)
        storage.saveProfile(new)
        use(new)
    }

    fun addPerson(text: String) = act {
        val old = profile ?: return@act
        val card = withContext(Dispatchers.Default) { Card.read(text) }
            ?: return@act say("This isn't a complete test card. Copy the whole text that the other phone shares.")
        if (card.code == state.value.me?.code) return@act say("This is your own card.")
        change(old.copy(people = old.people.filter { it.code != card.code } + card))
    }

    fun useRelay(text: String) = act {
        val old = profile ?: return@act
        val address = SorobanRelay.address(text)?.let(SorobanRelay::text) ?: return@act say("This isn't the onion address of a Soroban.")
        val wallet = (state.value.page as? Page.Relay)?.wallet
        searching?.cancel()
        if (wallet == null) return@act change(old.lookingAt(address, isBorrowed = state.value.servers.find { it.dojo == old.dojo }?.relay != address))
        manager?.move(wallet, address)
        state.update { it.copy(page = Page.Session(wallet), isSearching = false) }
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
                        state.update { it.copy(page = Page.Relay()) }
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

    /** The owner compared [code] with that person by voice. */
    fun acceptPhone(id: SessionId, person: String, code: String) = act { payments?.acceptPhone(id, ParticipantId(person), code); startListening() }

    /** Encrypts everything that is worth keeping. [password] is only needed the first time, or to change it. */
    fun makeBackup(password: String? = null) = working {
        val old = profile ?: return@working
        val backups = backups ?: return@working
        val sessions = state.value.sessions.filter { it.canPay }
        val now = System.currentTimeMillis()
        val contents = BackupContents(
            now, "messagingtest", NETWORK, BackupContents.Identity(old.name, old.entropy), old.people, old.dojo, old.relay, old.earlierRelays, old.isRelayBorrowed,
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
            contents.identity.entropy, contents.identity.name, contents.relay, contents.earlierRelays, contents.isRelayBorrowed, people = contents.people, dojo = contents.dojo,
            lock = Profile.Lock(opened.lock.publicKey, opened.lock.lockedKey), savedAt = contents.created,
            saved = restored.sessions.associate { it.id.value to it.phones() },
            reached = contents.wallets.associate { it.session.value to Profile.Reached(it.nextReceive, it.nextChange) },
        )
        storage.saveProfile(new)
        state.update { it.copy(chosenBackup = null) }
        use(new)
    }

    private fun Screen.with(new: Profile) = copy(hasBackupPassword = new.lock != null, savedAt = new.savedAt, saved = new.saved)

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

    private suspend fun change(new: Profile) {
        // If that failed when the app opened, the wallets' relay has to be written down before it changes here.
        manager?.open(profile?.relay)
        storage.saveProfile(new)
        show(new, Page.Home)
        if (new.relay != null && !new.isListeningOff) startListening()
    }

    private fun show(new: Profile, page: Page) {
        if (new.dojo != profile?.dojo) bitcoin = new.dojo?.let(network::bitcoin)
        profile = new
        transport?.lookAt(listOfNotNull(new.relay) + new.earlierRelays)
        val dojo = new.dojo?.let { (Pairing.read(it) as? Pairing.Valid)?.pairing?.label }
        val card = Card(new.name, identity!!.id.value, new.relay)
        state.update { it.copy(page = page, dojo = dojo, me = card, isRelayBorrowed = new.isRelayBorrowed, people = new.people, problem = null).with(new) }
    }

    /** Opens everything that belongs to the person. The wallets don't depend on which Dojo or Soroban is chosen. */
    private suspend fun use(new: Profile) {
        val person = withContext(Dispatchers.Default) { PayNymIdentity(new.entropy.hexToByteArray()) }.also { identity = it }
        val transport = AshigaruSorobanTransport(person, network::http, SorobanConfiguration(NETWORK, pollEvery)).also { this.transport = it }
        val manager = CollaborationManager(person.id, NETWORK, transport, storage.repository).also { this.manager = it }
        show(new, if (new.relay == null) Page.Dojo else Page.Home)
        val open = OpenVaults(vaults)
        backups = WalletBackups(open)
        val creator = WalletCreator(manager, open).also { this.creator = it }
        val payments = SharedPayments(manager, open).also { this.payments = it }
        scope.launch {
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
    }
}
