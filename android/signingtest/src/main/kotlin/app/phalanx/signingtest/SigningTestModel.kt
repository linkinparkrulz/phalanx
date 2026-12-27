package app.phalanx.signingtest

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.phalanx.signer.KeyProtection
import app.phalanx.signer.KeystoreKeys
import app.phalanx.signer.VaultException
import app.phalanx.signer.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class Screen(
    val isLoaded: Boolean = false,
    val wallet: Wallet? = null,
    /** What is running now. */
    val busy: String? = "Opening",
    /** An earlier wallet is here but can't be used. */
    val isBroken: Boolean = false,
    val problem: String? = null,
    val oldCopy: OldCopyResult? = null,
    val recovery: Recovery? = null,
    val replacement: ReplacementResult? = null,
    val words: Words? = null,
    val protection: KeyProtection? = null,
)

data class Recovery(val members: List<String>, val isSameWallet: Boolean)

/** Kept only while the words are on screen. Not a data class, so nothing prints them. */
class Words(val member: String, val shareNumber: Int, val words: List<String>)

/** One wallet may only be open once, so everything that touches the vaults takes its turn here. */
@OptIn(ExperimentalCoroutinesApi::class)
private val worker = Dispatchers.IO.limitedParallelism(1)

class SigningTestModel(app: Application) : AndroidViewModel(app) {
    private val practice by lazy { Practice(VaultStore(app)) }
    private val scratch = File(app.noBackupFilesDir, "scratch")
    private val state = MutableStateFlow(Screen())
    val screen = state.asStateFlow()

    init {
        run("Opening") {
            state.update { it.copy(protection = KeystoreKeys().protection()) }
            try {
                practice.load()
            } catch (e: Exception) {
                state.update { it.copy(isBroken = true) }
                throw e
            }
        }
    }

    fun create(threshold: Int, count: Int) = run("Making the keys") { practice.create(threshold, count) }

    fun confirmCodes() = run("Finishing the wallet") { practice.confirmCodes() }

    fun propose(signers: List<String>) = run("Preparing the payment") { practice.propose(signers) }

    fun approve(member: String, id: String) = run("Signing") { practice.approve(member, id) }

    fun clearPayments() = run("Clearing") { practice.clearPayments() }

    fun tryOldCopy() = run("Trying an old copy") {
        state.update { it.copy(oldCopy = null) }
        val result = practice.tryOldCopy(scratch)
        state.update { it.copy(oldCopy = result) }
    }

    fun recover() = run("Rebuilding from the words") {
        val before = practice.view()
        val members = before.members.takeLast(before.threshold).map { it.name }
        state.update { it.copy(recovery = null, oldCopy = null, replacement = null) }
        practice.recover(members)
        state.update { it.copy(recovery = Recovery(members, practice.view().descriptor == before.descriptor)) }
    }

    fun replacePhone() = run("Replacing the phone") {
        state.update { it.copy(replacement = null) }
        val result = practice.replacePhone(practice.view().members.last().name)
        state.update { it.copy(replacement = result) }
    }

    fun showWords(member: String) = run("Reading the words") {
        val backup = practice.words(member)
        state.update { it.copy(words = Words(member, backup.shareNumber.toInt(), backup.words)) }
    }

    fun hideWords() = state.update { it.copy(words = null) }

    fun delete() = run("Deleting") {
        practice.delete()
        state.update { Screen(isLoaded = true, protection = it.protection) }
    }

    private fun run(what: String, action: () -> Unit) {
        state.update { it.copy(busy = what, problem = null) }
        viewModelScope.launch(worker) {
            val problem = try {
                action()
                null
            } catch (e: Exception) {
                explain(e)
            }
            val wallet = if (state.value.isBroken) null else runCatching { practice.view() }.getOrNull()
            state.update { it.copy(isLoaded = true, busy = null, problem = problem, wallet = wallet) }
        }
    }

    override fun onCleared() {
        CoroutineScope(worker).launch { practice.close() }
    }
}

private fun explain(e: Exception) = when (e) {
    is VaultException.OldCopy -> "These files are an old copy, or their key is gone. They can't be used any more."
    is VaultException.Unfinished -> "The app stopped while it was making this wallet."
    is VaultException.NotEnough -> "There isn't enough for this payment and its fee."
    is VaultException.Storage -> "The phone couldn't save or read the wallet: ${e.reason}"
    is VaultException.Refused -> e.reason
    is VaultException.Invalid -> e.reason
    else -> e.message ?: e.javaClass.simpleName
}
