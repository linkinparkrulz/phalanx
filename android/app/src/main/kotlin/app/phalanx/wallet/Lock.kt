package app.phalanx.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.phalanx.designsystem.AmountDisplay
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.BrandMark
import app.phalanx.designsystem.LinkButton
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.designsystem.PinDots
import app.phalanx.designsystem.PinPad
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.BitcoinNetwork
import app.phalanx.phone.Page
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Everything that is shown until the PIN is right. */
@Composable
fun LockScreen(lock: AppLock) = PhalanxTheme(AmountDisplay(network = BitcoinNetwork.Testnet), NOTICE) {
    var isHelping by remember { mutableStateOf(false) }
    AppScaffold("Yumitori", navigation = null, isTitleShown = false, hasTopBar = false) {
        BrandMark(72.dp, Modifier.align(Alignment.CenterHorizontally).padding(top = 16.dp))
        PinCheck(lock, "Enter your PIN", lock::open) {}
        LinkButton("I forgot my PIN", { isHelping = !isHelping }, Modifier.align(Alignment.CenterHorizontally))
        if (isHelping) StatusBanner(
            "Nobody can reset it",
            "Without the PIN, the only way back is your backup. Delete this app's storage in Android's settings, or the whole app. That also deletes your " +
                "share of each wallet on this phone. Then restore your yumitori.txt with its password. Without a backup your shares would be lost for good, so try to remember the PIN first.",
            Tone.Info,
        )
    }
}

/** Asks for the PIN that is set now, and waits after too many wrong ones. */
@Composable
private fun PinCheck(lock: AppLock, title: String, check: suspend (String) -> AppLock.Answer, onRight: () -> Unit) {
    val scope = rememberCoroutineScope()
    var answer by remember { mutableStateOf<AppLock.Answer?>(null) }
    var isBusy by remember { mutableStateOf(false) }
    var seconds by remember { mutableLongStateOf(0L) }
    LaunchedEffect(answer, isBusy) {
        if (answer == null) lock.look()
        while (true) {
            seconds = lock.secondsLeft()
            if (seconds == 0L) break
            delay(500)
        }
    }
    val message = when {
        seconds >= 60 -> "Too many wrong tries. Wait ${(seconds + 59) / 60} min."
        seconds > 0 -> "Too many wrong tries. Wait $seconds s."
        answer == AppLock.Answer.Wrong -> "That isn't your PIN."
        answer == AppLock.Answer.Broken -> "This phone couldn't read or save its data, so the PIN can't be checked. Close the app, make sure that there is free storage, and try again."
        else -> null
    }
    PinEntry(title, message, enabled = !isBusy && seconds == 0L) { pin ->
        isBusy = true
        scope.launch {
            val new = check(pin)
            answer = new
            isBusy = false
            if (new == AppLock.Answer.Right) onRight()
        }
    }
}

/** Calls [onPin] as soon as the last digit is in, and starts again. */
@Composable
private fun PinEntry(title: String, message: String?, enabled: Boolean = true, onPin: (String) -> Unit) = Column(
    Modifier.fillMaxWidth().padding(top = 8.dp),
    verticalArrangement = Arrangement.spacedBy(20.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    // Not kept with the rest of the screen, because Android would write it down.
    var pin by remember { mutableStateOf("") }
    Text(title, Modifier.semantics { heading() }, style = AppType.screenTitle, color = AppColors.TextPrimary, textAlign = TextAlign.Center)
    PinDots(pin.length, AppLock.DIGITS)
    // Keeps its place while it is empty, so that the digits don't move under a finger.
    Text(message.orEmpty(), Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = AppType.body, color = AppColors.TextPrimary, textAlign = TextAlign.Center, minLines = 2)
    PinPad(enabled, { digit ->
        pin += digit
        if (pin.length == AppLock.DIGITS) onPin(pin.also { pin = "" })
    }, { pin = pin.dropLast(1) })
}

private enum class LockTask { Set, Change, TurnOff }

@Composable
fun LockSettingsScreen(ui: Ui) {
    val lock = ui.lock
    val scope = rememberCoroutineScope()
    var task by remember { mutableStateOf<LockTask?>(null) }
    var hasGivenOld by remember { mutableStateOf(false) }
    var first by remember { mutableStateOf<String?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    fun begin(new: LockTask?) {
        task = new
        hasGivenOld = false
        first = null
        message = null
    }
    BackHandler(task != null) { begin(null) }
    DetailScreen(ui, "App lock", onBack = { if (task != null) begin(null) else ui.actions.back() }) {
        when {
            task == null -> {
                if (lock.isOn) StatusBanner("The app asks for your PIN", "When you open it, and when you come back after more than a minute.", Tone.Success)
                BodyText("A PIN keeps someone who picks up your unlocked phone out of this app. You still get messages while the app is locked and running.")
                BodyText("Nobody can reset the PIN. If you forget it, you need your backup and its password. The PIN isn't in the backup.")
                if (lock.isOn) {
                    PrimaryButton("Change the PIN", { begin(LockTask.Change) })
                    SecondaryButton("Turn off the lock", { begin(LockTask.TurnOff) })
                } else {
                    if (ui.screen.unsaved.isNotEmpty()) StatusBanner("Make a backup first", "Without one, a forgotten PIN means that your shares are lost.", Tone.Warning, action = "Back up", onAction = { ui.open(Page.Backup) })
                    PrimaryButton("Set a PIN", { begin(LockTask.Set) }, icon = AppIcons.Lock)
                }
            }
            lock.isOn && !hasGivenOld -> PinCheck(lock, "Enter your PIN as it is now", lock::check) {
                if (task == LockTask.TurnOff) scope.launch { lock.turnOff(); begin(null) } else hasGivenOld = true
            }
            first == null -> PinEntry("Choose a PIN of ${AppLock.DIGITS} digits", message) { pin ->
                message = AppLock.weakness(pin)
                if (message == null) first = pin
            }
            else -> PinEntry("Enter the same PIN again", null) { pin ->
                if (pin != first) {
                    first = null
                    message = "The two were different. Start again."
                } else {
                    scope.launch {
                        if (lock.set(pin)) begin(null)
                        else {
                            first = null
                            message = "This phone couldn't save the PIN. Make sure that there is free storage."
                        }
                    }
                }
            }
        }
    }
}
