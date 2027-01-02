package app.phalanx.wallet

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import app.phalanx.collaboration.TransportState
import app.phalanx.designsystem.AddWordButton
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DiceEntry
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PassphraseStep
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RolledPassphrase
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.ServiceRow
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.dojo.TorState
import app.phalanx.model.Denomination
import app.phalanx.model.Diceware
import app.phalanx.phone.BackupPage
import app.phalanx.phone.Page
import app.phalanx.phone.backupText
import app.phalanx.phone.listeningText
import app.phalanx.phone.relayLabel

@Composable
fun NetworkScreen(ui: Ui) = TopScreen(ui, "Network") {
    val screen = ui.screen
    val relay = screen.me?.relay
    Section("Connections") {
        val isTorOn = screen.tor is TorState.On
        ServiceRow("Tor", if (isTorOn) "Connected" else screen.waiting("Not connected"), isTorOn)
        RowDivider()
        val isRelayOn = isTorOn && screen.isListening && screen.connections[relay] == TransportState.CONNECTED
        ServiceRow("Messages", listeningText(screen), isRelayOn)
        RowDivider()
        ToggleRow("Send and receive messages", "Invitations and payments need it", screen.isListening, ui.actions.listen)
    }
    Section("Servers") {
        NavigationRow("Dojo", screen.dojo ?: "Not chosen yet", AppIcons.Coins) { ui.open(Page.Dojo) }
        RowDivider()
        NavigationRow("Soroban", "${relay?.let(::relayLabel) ?: "Not chosen yet"} · ${if (screen.isRelayBorrowed) "Not your Dojo's" else "For messages"}", AppIcons.Network) { ui.open(Page.Relay()) }
        screen.meeting?.let {
            RowDivider()
            DetailRow("Also looks at", relayLabel(it), technical = true)
        }
        RowDivider()
        DetailRow("Bitcoin network", "Testnet4")
    }
    BodyText("Your Dojo finds coins and sends payments. Its Soroban passes on encrypted messages between phones. The app reaches both only through Tor.")
}

@Composable
fun SettingsScreen(ui: Ui) = TopScreen(ui, "Settings") {
    val settings = ui.settings
    val context = LocalContext.current
    Section("Privacy") {
        ToggleRow("Hide balances", "Hides every amount, including from screen readers", settings.hideBalances) { on -> ui.change { it.copy(hideBalances = on) } }
        RowDivider()
        ToggleRow("Block screenshots", "Backup screens are always blocked", settings.blockScreenshots) { on -> ui.change { it.copy(blockScreenshots = on) } }
        RowDivider()
        NavigationRow("App lock", if (ui.lock.isOn) "Asks for your PIN" else "Off. No PIN is needed to open the app", AppIcons.Lock) { ui.open(MainPage.Lock) }
    }
    Section("Amounts") {
        ChoiceRow("BTC", "Eight decimals, like 0.12840000", settings.denomination == Denomination.Btc) { ui.change { it.copy(denomination = Denomination.Btc) } }
        RowDivider()
        ChoiceRow("Sats", "Whole satoshis, like 12,840,000", settings.denomination == Denomination.Sats) { ui.change { it.copy(denomination = Denomination.Sats) } }
    }
    Section("Recovery") { NavigationRow("Backup", backupText(ui.screen), AppIcons.Shield) { ui.open(Page.Backup) } }
    Section("About") {
        DetailRow("Version", remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() })
        RowDivider()
        NavigationRow("Licenses", "Free software, without any warranty", AppIcons.Document) { ui.open(Page.Licenses) }
    }
}

@Composable
fun BackupScreen(ui: Ui) = DetailScreen(ui, "Backup") {
    BackupPage(ui.screen, ui.actions, rollDice = {
        ui.dice.forget()
        ui.dice.model.begin()
        ui.open(MainPage.Dice)
    })
}

/** The backup's password from real dice, one word at a time. The app never writes it down, and never rolls by itself. */
@Composable
fun DiceScreen(ui: Ui) {
    val model = ui.dice.model
    val leave = {
        ui.dice.forget()
        ui.actions.back()
    }
    // Before the first word there is nothing to go back to here.
    val back = { if (model.step == PassphraseStep.Roll && model.rolls.isEmpty() || !model.back()) leave() }
    BackHandler { back() }
    if (model.step != PassphraseStep.Review) {
        DetailScreen(ui, model.wordTitle, back, mainAction = { AddWordButton(model) }) { DiceEntry(model) }
        return
    }
    var hasWritten by remember { mutableStateOf(false) }
    DetailScreen(ui, "Your backup password", back) {
        RolledPassphrase(model.rolls)
        StatusBanner(
            "Write it down now, exactly as shown", "The dashes are part of it. The app can't show it again, and without it nobody can open the backup.", Tone.Warning,
        )
        AppCard { CheckRow("I wrote it down", "With its dashes", hasWritten, { hasWritten = it }) }
        SecondaryButton("Add another word", model::rollAnother, icon = AppIcons.Add)
        PrimaryButton("Make the backup with it", {
            val password = Diceware.passphrase(model.rolls)
            leave()
            ui.actions.makeBackup(password)
        }, enabled = hasWritten)
    }
}
