package app.phalanx.ui

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BitcoinAmount
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PayNymRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.SecureTextField
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.SetupPath
import app.phalanx.model.Wallet

/*
 * Restoring is practice: nothing can be typed and no file can be opened, so nobody can give the demo
 * real recovery words or a real backup. Every path ends in sample accounts.
 */

@Composable
fun RestoreWalletScreen(ui: Ui) = DetailScreen(ui, "Restore a wallet") {
    Section("What do you have?") {
        NavigationRow(
            SetupPath.Words.title, "Personal accounts and PayNym. Not collaborative signing, labels or contacts.", AppIcons.Edit,
        ) { ui.go(startOf(ui, SetupPath.Words)) }
        RowDivider()
        NavigationRow(
            SetupPath.Ashigaru.title, "ashigaru.txt. Personal accounts, PayNym and labels. Not collaborative signing.", AppIcons.Document,
        ) { ui.go(startOf(ui, SetupPath.Ashigaru)) }
        RowDivider()
        NavigationRow(
            SetupPath.Samourai.title, "samourai.txt, versions 1 and 2, and older files without a version number. Restores the same things.",
            AppIcons.Document,
        ) { ui.go(startOf(ui, SetupPath.Samourai)) }
        RowDivider()
        NavigationRow(
            SetupPath.Phalanx.title, "yumitori.txt. Everything, including your part in the shared accounts it covers.", AppIcons.Shield,
        ) { ui.go(startOf(ui, SetupPath.Phalanx)) }
    }
    NothingReal()
}

@Composable
private fun NothingReal() = StatusBanner(
    "Never use a real wallet here",
    "This is a demo and can't protect recovery words or backups, so it doesn't accept any.",
    Tone.Error,
)

@Composable
fun EnterRecoveryScreen(ui: Ui, path: SetupPath) = DetailScreen(ui, path.title) {
    NothingReal()
    when (path) {
        SetupPath.Create, SetupPath.Words -> EnterWords()
        SetupPath.Share -> {
            BodyText("This is the recovery material you saved for a shared account: 25 share words, your share number and the account's public details.")
            Disabled("Share words")
            Disabled("Share number")
            BodyText("It restores your share of that one account. It doesn't restore a personal wallet or PayNym, and one share can't spend alone.")
        }
        else -> {
            BodyText("Yumitori reads a copy and never changes your original file.")
            AppCard { DetailRow("File", "${path.fileName} (sample)", technical = true) }
            Disabled("BIP39 passphrase")
            BodyText("The file opens with the wallet's BIP39 passphrase, the one used with its recovery words. There is no separate password.")
        }
    }
    val next = if (path == SetupPath.Words) Route.ChooseDojo(path) else Route.RestoreSummary(path)
    PrimaryButton(if (path == SetupPath.Words || path == SetupPath.Share) "Use sample words" else "Open the sample file", { ui.go(next) })
}

@Composable
private fun EnterWords() {
    var isAdvanced by rememberSaveable { mutableStateOf(false) }
    Disabled("Recovery words")
    Disabled("BIP39 passphrase, if the wallet has one")
    BodyText("A wrong passphrase opens a different, empty wallet. Compare the master fingerprint with the one you wrote down.")
    AppCard {
        DetailRow("Master fingerprint", "sample", technical = true)
        RowDivider()
        NavigationRow("Account discovery", "Usually fine as it is", AppIcons.Settings, isOpen = isAdvanced) { isAdvanced = !isAdvanced }
        if (isAdvanced) {
            RowDivider()
            DetailRow("Account types", "Native SegWit, Taproot, Nested SegWit, Legacy and PayNym")
            RowDivider()
            DetailRow("Account numbers", "0 to 4")
            RowDivider()
            DetailRow("Unused addresses to check", "20 for each account")
        }
    }
}

@Composable
private fun Disabled(label: String) =
    SecureTextField(rememberTextFieldState(), label, enabled = false, support = "Typing is turned off in the demo")

private class Found(val title: String, val detail: String)

/** What the sample file says it holds, before anything is restored. */
private fun contents(path: SetupPath): List<Found> = when (path) {
    SetupPath.Phalanx -> listOf(
        Found("Personal wallet", "Deposit and Taproot"),
        Found("PayNym and contacts", "With labels and settings"),
        Found("Shared accounts", "Family Vault, Business Treasury, Joint Account and Practice Wallet"),
    )
    SetupPath.Share -> listOf(
        Found("Family Vault", "2-of-3, share number 3"),
    )
    else -> listOf(
        Found("Personal wallet", "Deposit and Legacy"),
        Found("PayNym and contacts", "With labels"),
        Found("Postmix and Bad bank", "From Whirlpool. Yumitori keeps them but can't spend from them."),
    )
}

@Composable
fun RestoreSummaryScreen(ui: Ui, path: SetupPath) = DetailScreen(ui, "Check what was found") {
    var isRight by rememberSaveable { mutableStateOf(false) }
    AppCard {
        DetailRow("Format", if (path == SetupPath.Share) "Collaborative recovery material" else path.title)
        RowDivider()
        DetailRow(
            "Version",
            when (path) {
                SetupPath.Ashigaru -> "2"
                SetupPath.Samourai -> "2, written since December 2020"
                else -> "1 (proposed)"
            },
        )
        RowDivider()
        DetailRow("Bitcoin network", "Mainnet, taken from the ${if (path == SetupPath.Share) "material" else "file"}")
    }
    Section("Inside") { DividedRows(contents(path)) { DetailRow(it.title, it.detail) } }
    when (path) {
        SetupPath.Ashigaru, SetupPath.Samourai -> StatusBanner(
            "Using both apps?",
            "Labels and frozen coins don't travel between them, so Yumitori could spend a coin you froze in ${path.title.substringBefore(' ')}.",
            Tone.Info,
        )
        else -> LostPhoneWarning()
    }
    AppCard { CheckRow("This is what I want to restore", "Nothing has been restored yet", isRight, { isRight = it }) }
    PrimaryButton("Continue", { ui.go(Route.ChooseDojo(path)) }, enabled = isRight)
}

/** A copy of a share is still a share, so restoring one never cancels the phone that is gone. */
@Composable
private fun LostPhoneWarning() = StatusBanner(
    "A lost phone's share still works",
    "Restoring here doesn't cancel it. If the phone was stolen, move the funds to a new shared account with the others.",
    Tone.Warning,
)

@Composable
fun AccountsFoundScreen(ui: Ui, path: SetupPath) = DetailScreen(
    ui, if (path == SetupPath.Share) "Participation restored" else "Accounts found",
) {
    val (spendable, kept) = ui.state.personalAccounts.partition { it.isSpendable }
    val identity = ui.state.identity
    if (path != SetupPath.Share) {
        Section("Personal") { DividedRows(spendable) { FoundRow(it) } }
        if (kept.isNotEmpty()) {
            Section("Kept, but not spendable") { DividedRows(kept) { FoundRow(it) } }
            BodyText("Yumitori keeps these apart from Deposit and can't spend from them. Use the app they came from.")
        }
        if (identity != null) {
            Section("PayNym") {
                PayNymRow(identity.name, identity.paymentCode, isVerified = true, relation = "Already yours, so it wasn't claimed again")
            }
        }
    }
    if (path.restoresShares) {
        Section("Shared accounts") { DividedRows(ui.state.sharedAccounts) { DetailRow(it.name, "${it.threshold.label}. Your share is back.") } }
        BodyText("Your share can't spend alone. A payment that was part way through signing has to start again.")
        LostPhoneWarning()
    } else {
        StatusBanner(
            "Collaborative signing isn't included",
            "If you shared accounts in Yumitori, restore them from a Yumitori backup or their own recovery material.",
            Tone.Info,
        )
    }
    if (ui.state.backup == null) {
        BodyText("Make a Yumitori backup next. It holds ${if (path == SetupPath.Share) "your shares" else "your personal wallet, and later your part in shared accounts,"} in one encrypted file.")
        PrimaryButton("Make a Yumitori backup", { ui.replace(Route.Backup) })
        SecondaryButton("Later", ui.back)
    } else {
        PrimaryButton("Open my accounts", ui.back)
    }
}

@Composable
private fun FoundRow(wallet: Wallet) = DetailRow(wallet.name) { BitcoinAmount(wallet.confirmed, style = AppType.rowBalance) }
