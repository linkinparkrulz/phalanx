package app.phalanx.messagingtest

import android.app.Application
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.dojo.Tor
import app.phalanx.proposals.PaymentStage
import app.phalanx.signer.VaultStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.io.File
import kotlin.time.Duration.Companion.minutes

class PhoneModel(app: Application) : AndroidViewModel(app) {
    private val tor = tor(app)
    val phone = Phone(Storage(app.noBackupFilesDir, ::keystoreKey), VaultStore(app), TorNetwork(tor), viewModelScope)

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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val phone = viewModel<PhoneModel>().phone
            val screen by phone.screen.collectAsStateWithLifecycle()
            // In its deep sleep, a phone stops all apps from using the network. So it stays awake while others are expected to answer.
            val isAwaited = screen.isListening && (screen.sessions.any { !it.state.isOver } || screen.payments.values.any { wallet -> wallet.payments.any { it.stage == PaymentStage.WAITING } })
            LaunchedEffect(isAwaited) {
                if (isAwaited) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // Android only lets an app that is on screen start this, and listening can begin a moment before that.
            LaunchedEffect(screen.isListening) {
                if (screen.isListening) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { ListeningService.set(applicationContext, true) }
            }
            // A payment to the wallet should show up without a tap, also after a look at another app.
            val wallet = (screen.page as? Page.Session)?.id
            LaunchedEffect(wallet) {
                if (wallet != null) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    while (true) {
                        phone.lookAgain(wallet)
                        delay(1.minutes)
                    }
                }
            }
            PhalanxTheme(notice = NOTICE) {
                val isFirst = screen.page in setOf(Page.Opening, Page.Name, Page.Home) || screen.page == Page.Dojo && !screen.isSetUp
                BackHandler(enabled = !isFirst, onBack = phone::back)
                TestApp(screen, Actions(phone, ::share))
            }
        }
    }

    private fun share(text: String) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, null))
    }
}
