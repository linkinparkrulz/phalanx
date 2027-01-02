package app.phalanx.wallet

import android.app.Application
import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phalanx.designsystem.PassphraseModel
import app.phalanx.phone.Actions
import app.phalanx.phone.Device
import app.phalanx.phone.Page
import app.phalanx.phone.Phone
import app.phalanx.phone.PhoneActivity
import app.phalanx.phone.Screen
import app.phalanx.phone.keystoreKey
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import java.io.File
import kotlin.time.Duration.Companion.minutes

class MainActivity : PhoneActivity() {
    @Composable
    override fun Content(phone: Phone, screen: Screen, device: Device) {
        val model = viewModel<AppModel>()
        // The list shows every balance, so it looks at one wallet after the other.
        LaunchedEffect(screen.page == Page.Home) {
            if (phone.screen.value.page == Page.Home) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (true) {
                    // Without coins to show, there may only have been no connection yet.
                    val isNew = phone.screen.first { it.isSetUp }.run { finished.any { payments[it.id]?.coins == null } }
                    for (wallet in phone.screen.value.finished) {
                        phone.lookAgain(wallet.id)
                        phone.screen.first { it.looking == null }
                    }
                    delay(if (isNew) 1.minutes else 5.minutes)
                }
            }
        }
        val actions = Actions(phone, device.share, device.saveBackup, device.openBackup)
        PhalanxApp(screen, actions, model.settings, model::change, model.dice, model.lock)
    }

    private val lock get() = ViewModelProvider(this)[AppModel::class.java].lock

    /** What was typed on the pages behind the lock stays as it was. */
    @Composable
    override fun Gate(content: @Composable () -> Unit) {
        val lock = lock
        val holder = rememberSaveableStateHolder()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) LaunchedEffect(lock.isOn) { setRecentsScreenshotEnabled(!lock.isOn) }
        if (lock.isOpen) holder.SaveableStateProvider("app", content) else LockScreen(lock)
    }

    override fun onStart() {
        lock.returned()
        super.onStart()
    }

    override fun onStop() {
        super.onStop()
        lock.left()
    }
}

/** What belongs to this app alone, and not to its owner's wallets. */
class AppModel(app: Application) : AndroidViewModel(app) {
    private val store = SettingsStore(app)
    var settings by mutableStateOf(store.load())
        private set

    val lock = AppLock(File(app.noBackupFilesDir, "pin"), ::keystoreKey)

    /** Dice are a secret, so they only exist here. */
    val dice = Dice()

    fun change(change: (Settings) -> Settings) {
        settings = change(settings).also(store::save)
    }
}

/** A passphrase that is being rolled, for as long as its page is open. */
class Dice {
    var model by mutableStateOf(PassphraseModel())
        private set

    fun forget() {
        model = PassphraseModel()
    }
}
