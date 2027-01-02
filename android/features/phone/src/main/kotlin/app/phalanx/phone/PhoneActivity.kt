package app.phalanx.phone

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phalanx.backup.BackupFile
import app.phalanx.dojo.Tor
import app.phalanx.proposals.PaymentStage
import app.phalanx.signer.VaultStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.time.Duration.Companion.minutes

internal class PhoneModel(app: Application) : AndroidViewModel(app) {
    private val tor = tor(app)
    val phone = Phone(Storage(app.noBackupFilesDir, ::keystoreKey), VaultStore(app), TorNetwork(tor), viewModelScope, app = app.packageName.removePrefix("app.phalanx."))

    init {
        viewModelScope.launch {
            phone.screen.map { it.isListening }.distinctUntilChanged().collect { ListeningService.set(app, it) }
        }
    }

    override fun onCleared() {
        ListeningService.set(getApplication(), false)
        tor.stop()
    }

    private companion object {
        private var shared: Tor? = null

        /** Two Tors can't share a folder, and a new screen can open before the old one is gone. */
        fun tor(app: Application) = shared ?: Tor(File(app.noBackupFilesDir, "tor")).also { shared = it }
    }
}

/** What the screens can ask of Android. */
class Device(val share: (String) -> Unit = {}, val saveBackup: () -> Unit = {}, val openBackup: () -> Unit = {})

/** Runs one person's [Phone] for as long as the app is open. Each app only adds its screens. */
abstract class PhoneActivity : ComponentActivity() {
    @Composable
    protected abstract fun Content(phone: Phone, screen: Screen, device: Device)

    /** Can hold back [content]. Until it is shown for the first time, nothing of the phone's owner is read or connected. */
    @Composable
    protected open fun Gate(content: @Composable () -> Unit) = content()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent { Gate { Open() } }
    }

    @Composable
    private fun Open() {
        val phone = viewModel<PhoneModel>().phone
        val screen by phone.screen.collectAsStateWithLifecycle()
        // In its deep sleep, a phone stops all apps from using the network. So it stays awake while others are expected to answer.
        val isAwaited = screen.isListening && (screen.sessions.any { !it.state.isOver } || screen.payments.values.any { it.isLinking } || screen.payments.values.any { wallet -> wallet.payments.any { it.stage == PaymentStage.WAITING } })
        DisposableEffect(isAwaited) {
            if (isAwaited) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
        }
        // Android only lets an app that is on screen start this, and listening can begin a moment before that.
        LaunchedEffect(screen.isListening) {
            if (screen.isListening) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { ListeningService.set(applicationContext, true) }
        }
        // A payment to the wallet should show up without a tap, also after a look at another app.
        val wallet = (screen.page as? Page.OfWallet)?.id
        LaunchedEffect(wallet) {
            if (wallet != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    phone.lookAgain(wallet)
                    delay(1.minutes)
                }
            }
        }
        BackHandler(enabled = screen.behind.isNotEmpty(), onBack = phone::back)
        Content(phone, screen, device)
    }

    private val device = Device(::share, ::saveBackup, ::openBackup)

    /** The answer can come to a new screen, after Android closed the old one. */
    private val phone get() = ViewModelProvider(this)[PhoneModel::class.java].phone

    private val saving = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { place ->
        val text = phone.screen.value.newBackup
        if (place != null) lifecycleScope.launch { phone.backupSaved(text != null && write(place, text)) }
    }

    private val opening = registerForActivityResult(ActivityResultContracts.OpenDocument()) { place ->
        if (place != null) lifecycleScope.launch { phone.chooseBackup(read(place)) }
    }

    private fun saveBackup() = choosing { saving.launch(BackupFile.NAME) }

    private fun openBackup() = choosing { opening.launch(arrayOf("*/*")) }

    private fun choosing(action: () -> Unit) = try {
        action()
    } catch (_: ActivityNotFoundException) {
        phone.noFiles()
    }

    /** True only if the same text comes back. */
    private suspend fun write(place: Uri, text: String): Boolean = withContext(Dispatchers.IO) {
        try {
            contentResolver.openOutputStream(place, "wt")!!.use { it.write(text.encodeToByteArray()) }
            read(place) == text
        } catch (_: Exception) {
            // Each app that keeps files fails in its own way.
            false
        }
    }

    private suspend fun read(place: Uri): String? = withContext(Dispatchers.IO) {
        try {
            contentResolver.openInputStream(place)!!.use { file ->
                val bytes = ByteArrayOutputStream()
                val part = ByteArray(64 * 1024)
                while (bytes.size() <= BackupFile.MAX_BYTES) {
                    val count = file.read(part)
                    if (count < 0) return@withContext bytes.toByteArray().decodeToString()
                    bytes.write(part, 0, count)
                }
                null
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }
}
