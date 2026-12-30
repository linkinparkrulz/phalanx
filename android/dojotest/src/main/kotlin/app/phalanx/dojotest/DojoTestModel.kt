package app.phalanx.dojotest

import android.app.Application
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.phalanx.designsystem.decodePicture
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoBay
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.DojoStatus
import app.phalanx.dojo.Listing
import app.phalanx.dojo.Listings
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.PayNym
import app.phalanx.dojo.Problem
import app.phalanx.dojo.Reach
import app.phalanx.dojo.SignedTransaction
import app.phalanx.dojo.Soroban
import app.phalanx.dojo.Tor
import app.phalanx.dojo.TorState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import kotlin.time.Duration.Companion.minutes

data class Screen(
    val tor: TorState = TorState.Off,
    /** The paired Dojo's shortened address. */
    val dojo: String? = null,
    /** What is running now. */
    val busy: String? = null,
    val problem: String? = null,
    val status: DojoStatus? = null,
    val soroban: SorobanCheck? = null,
    val reach: Reach? = null,
    val reports: List<AddressReport> = emptyList(),
    val sentTxid: String? = null,
    /** Dojo Bay's list, while choosing from it. */
    val listings: Listings? = null,
    /** The one that was tapped, before pairing with it. */
    val chosen: Listing? = null,
    /** The owners' PayNyms, by payment code. One that is missing is still being looked up. */
    val owners: Map<String, Owner> = emptyMap(),
)

/** Both are null if the PayNym directory doesn't know the owner's code or can't be reached. */
data class Owner(val name: String? = null, val picture: ImageBitmap? = null)

sealed interface SorobanCheck {
    data object Answers : SorobanCheck
    data object NotShared : SorobanCheck
    data class Failed(val problem: Problem) : SorobanCheck
}

class DojoTestModel(app: Application) : AndroidViewModel(app) {
    private val store = PairingStore(File(app.noBackupFilesDir, "pairing"))
    private val tor = tor(app)
    private val state = MutableStateFlow(Screen())
    val screen = state.asStateFlow()

    private var pairing: Pairing? = null
    private var dojo: Dojo? = null
    private var job: Job? = null
    private var ownersJob: Job? = null

    init {
        viewModelScope.launch { tor.state.collect { new -> state.update { it.copy(tor = new) } } }
        run("Opening") {
            withContext(Dispatchers.IO) { store.load() }?.let {
                use(it)
                check()
            }
        }
    }

    /** Pairs with whatever [text] holds, unless it isn't a pairing. */
    fun pair(text: String) {
        when (val result = Pairing.read(text)) {
            is Pairing.Valid -> pair(result.pairing)
            is Pairing.Invalid -> state.update { it.copy(problem = result.fault.text) }
        }
    }

    /** The pairing is kept only once the Dojo has accepted it and shown the right network. */
    fun pair(new: Pairing) = run("Pairing") {
        use(new)
        try {
            check()
        } catch (e: DojoException) {
            if (e.problem == Problem.BadKey || e.problem is Problem.WrongNetwork) forgetNow()
            throw e
        }
    }

    fun checkAgain() = run("Checking the Dojo") { check() }

    fun openDojoBay() = run("Reading Dojo Bay's list. This can take two minutes") {
        connectTor()
        val directory = DojoBay(tor)
        try {
            val list = directory.list()
            state.update { it.copy(listings = list) }
            findOwners(list.testnet.map { it.ownerCode }.distinct())
        } finally {
            directory.close()
        }
    }

    /** Fills in the names and pictures as they arrive. The list works without them. */
    private fun findOwners(codes: List<String>) {
        ownersJob?.cancel()
        val known = state.value.owners.filterValues { it.name != null && it.picture != null }
        state.update { it.copy(owners = known) }
        ownersJob = viewModelScope.launch {
            val payNym = PayNym(tor)
            try {
                coroutineScope {
                    for (code in codes - known.keys) launch {
                        val profile = payNym.find(code)
                        val owner = Owner(profile.name, withContext(Dispatchers.Default) { decodePicture(profile.picture) })
                        state.update { it.copy(owners = it.owners + (code to owner)) }
                    }
                }
            } finally {
                payNym.close()
            }
        }
    }

    fun choose(listing: Listing) = state.update { it.copy(chosen = listing) }

    /** From the chosen Dojo to the list, and from the list to the start. */
    fun back() = if (state.value.chosen != null) state.update { it.copy(chosen = null) } else closeDojoBay()

    private fun closeDojoBay() {
        ownersJob?.cancel()
        state.update { it.copy(listings = null) }
    }

    fun lookUp(text: String) {
        val addresses = text.split(Regex("[\\s,]+")).filter { it.isNotEmpty() }
        val wrong = addresses.firstOrNull { Dojo.address(it) == null }
        if (addresses.isEmpty() || wrong != null) {
            state.update { it.copy(problem = if (wrong == null) "Enter a testnet address." else "This isn't a testnet address: ${wrong.take(80)}") }
            return
        }
        run("Looking up the addresses") {
            state.update { it.copy(reports = emptyList()) }
            val reports = connected().lookUp(addresses)
            state.update { it.copy(reports = reports) }
        }
    }

    fun broadcast(text: String) {
        val transaction = SignedTransaction.read(text)
        if (transaction == null) {
            state.update { it.copy(problem = "This isn't one complete, signed transaction.") }
            return
        }
        run("Sending the transaction") {
            state.update { it.copy(sentTxid = null) }
            val txid = connected().broadcast(transaction)
            state.update { it.copy(sentTxid = txid) }
        }
    }

    fun checkReach() = run("Leaving a test message and looking for it on other Dojos") {
        state.update { it.copy(reach = null) }
        connectTor()
        val soroban = Soroban(state.value.status?.soroban ?: return@run, tor)
        try {
            val reach = soroban.checkReach()
            state.update { it.copy(reach = reach) }
        } finally {
            soroban.close()
        }
    }

    fun cancel() {
        job?.cancel()
        state.update { it.copy(busy = null) }
    }

    fun forget() {
        cancel()
        forgetNow()
    }

    private fun forgetNow() {
        dojo?.close()
        dojo = null
        pairing = null
        store.forget()
        state.update { Screen(tor = it.tor, busy = it.busy, owners = it.owners) }
    }

    private fun use(new: Pairing) {
        dojo?.close()
        ownersJob?.cancel()
        pairing = new
        dojo = Dojo(new, tor)
        state.update { Screen(tor = it.tor, busy = it.busy, dojo = new.label, owners = it.owners) }
    }

    private suspend fun check() {
        state.update { it.copy(status = null, soroban = null, reach = null) }
        val status = connected().connect()
        pairing?.let { withContext(Dispatchers.IO) { store.save(it) } }
        state.update { it.copy(status = status) }
        val address = status.soroban
        val result = if (address == null) {
            SorobanCheck.NotShared
        } else {
            val soroban = Soroban(address, tor)
            try {
                soroban.check()
                SorobanCheck.Answers
            } catch (e: DojoException) {
                SorobanCheck.Failed(e.problem)
            } finally {
                soroban.close()
            }
        }
        state.update { it.copy(soroban = result) }
    }

    private suspend fun connected(): Dojo {
        connectTor()
        return checkNotNull(dojo)
    }

    private suspend fun connectTor() {
        tor.start()
        val end = withTimeoutOrNull(3.minutes) { tor.state.first { it is TorState.On || it is TorState.Stuck } }
        if (end is TorState.Stuck && end.reason != null) throw DojoException(Problem.TorFailed(end.reason.orEmpty()))
        if (end !is TorState.On) throw DojoException(Problem.TorOff)
    }

    private fun run(what: String, action: suspend () -> Unit) {
        job?.cancel()
        state.update { it.copy(busy = what, problem = null) }
        job = viewModelScope.launch {
            val problem = try {
                action()
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: DojoException) {
                e.problem.text
            } catch (e: Exception) {
                "Something unexpected went wrong (${e.javaClass.simpleName})."
            }
            state.update { it.copy(busy = null, problem = problem) }
        }
    }

    override fun onCleared() {
        dojo?.close()
        tor.stop()
    }

    private companion object {
        private var shared: Tor? = null

        /** Two Tors can't share a folder, and a new screen can open before the old one is gone. */
        fun tor(app: Application) = shared ?: Tor(File(app.noBackupFilesDir, "tor")).also { shared = it }
    }
}
