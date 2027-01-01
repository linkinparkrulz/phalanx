package app.phalanx.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.BACKUP_REMINDER_MILLIS
import app.phalanx.model.DemoAction
import app.phalanx.model.DemoState
import app.phalanx.model.Wallet
import app.phalanx.model.WalletStage

/** "Family Vault, Joint Account and Trip Fund" */
fun names(wallets: List<Wallet>): String {
    val names = wallets.map { it.name }
    return if (names.size < 2) names.joinToString() else names.dropLast(1).joinToString() + " and " + names.last()
}

fun backupSummary(state: DemoState, now: Long): String {
    if (state.missingFromBackup.isNotEmpty()) return "New backup required"
    val backup = state.backup ?: return "No backup file yet"
    val suffix = if (now - backup.checkedAt > BACKUP_REMINDER_MILLIS) ", time to check it again" else ""
    return "Made ${ago(backup.madeAt, now)}$suffix"
}

/** Says which accounts would be lost, on the network being looked at. */
@Composable
fun BackupNotice(ui: Ui) {
    val missing = ui.state.missingFromBackup.filter { it.network == ui.state.network.bitcoin }
    if (missing.isEmpty()) return
    StatusBanner(
        "New backup required",
        (if (ui.state.backup == null) "No backup holds your share of ${names(missing)}." else "Your last backup doesn't cover ${names(missing)}.") +
            " Recovery words can't bring back a share.",
        Tone.Warning, action = "Back up now", onAction = { ui.go(Route.Backup) },
    )
}

@Composable
fun BackupScreen(ui: Ui) = DetailScreen(ui, "Backup") {
    var hasFile by rememberSaveable { mutableStateOf(false) }
    var canOpen by rememberSaveable { mutableStateOf(false) }
    var isChecked by rememberSaveable { mutableStateOf(false) }
    var isAdvanced by rememberSaveable { mutableStateOf(false) }
    val state = ui.state
    val backup = state.backup
    val missing = state.missingFromBackup
    val secret = if (state.hasPersonalWallet) "passphrase" else "backup password"

    Section("Back up Yumitori", color = AppColors.TextPrimary) {
        DetailRow("Your encrypted backup contains your personal wallet and your participation in collaborative wallets.", "Your recovery words alone do not restore collaborative signing authority.")
    }
    if (missing.isNotEmpty()) {
        StatusBanner(
            "New backup required",
            (if (backup == null) "No backup holds your share of ${names(missing)}." else "${names(missing)} came after your last backup, so it can't restore your share.") +
                " Recovery words can't either.",
            Tone.Warning,
        )
    }
    Section("Last backup") {
        if (backup == null) {
            DetailRow("yumitori.txt", "Not made yet")
        } else {
            DetailRow("Made", "${dateTime(backup.madeAt)}, ${ago(backup.madeAt, ui.now)}")
            RowDivider()
            DetailRow("Checked", ago(backup.checkedAt, ui.now))
        }
        RowDivider()
        DetailRow(
            "Opens with",
            if (state.hasPersonalWallet) "Your wallet's BIP39 passphrase" else "A backup password, because there is no personal wallet",
        )
    }
    Section("What it covers") {
        DividedRows(state.wallets) { wallet ->
            val name = if (state.wallets.map { it.network }.distinct().size > 1) "${wallet.name}, ${wallet.network.title.lowercase()}" else wallet.name
            DetailRow(
                name,
                when {
                    wallet.stage < WalletStage.NeedsBackup -> "Setup isn't finished"
                    wallet.id in backup?.covers.orEmpty() -> "Covered"
                    wallet.isPersonal -> "Not covered, but your recovery words restore it"
                    else -> "Not covered"
                },
            )
        }
    }
    AppCard {
        CheckRow("I'll keep the file off this phone", "The demo doesn't create a file", hasFile, { hasFile = it })
        RowDivider()
        CheckRow("I know the $secret that opens it", "Without it, nobody can open the file", canOpen, { canOpen = it })
    }
    PrimaryButton(if (backup == null) "Make backup" else "Update backup", {
        ui.act(DemoAction.MakeBackup)
        ui.back()
    }, enabled = hasFile && canOpen)
    if (backup != null) {
        if (isChecked) StatusBanner("The backup opens", "It matches the accounts it covers (simulated).", Tone.Success)
        SecondaryButton("Check the last backup", {
            ui.act(DemoAction.CheckBackup)
            isChecked = true
        })
    }
    AppCard {
        if (state.hasPersonalWallet) {
            NavigationRow("Recovery words", "For your personal wallet only", AppIcons.Document) { ui.go(Route.RecoveryWords(isOnboarding = false)) }
            RowDivider()
        }
        NavigationRow("Advanced", "Separate recovery exports", AppIcons.Settings, isOpen = isAdvanced) { isAdvanced = !isAdvanced }
        if (isAdvanced) {
            RowDivider()
            DetailRow("Personal wallet only", "Leaves out every shared account. Turned off in the demo.")
            RowDivider()
            DetailRow("One shared account", "Your share words, share number and the account's public details. Turned off in the demo.")
        }
    }
}
