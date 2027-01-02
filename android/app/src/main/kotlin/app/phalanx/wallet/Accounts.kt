package app.phalanx.wallet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BalanceHeader
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.BrandHeader
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.ReorderableRows
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.WalletCard
import app.phalanx.model.Sats
import app.phalanx.phone.ListeningBanner
import app.phalanx.phone.Page
import app.phalanx.phone.Screen
import app.phalanx.phone.UnsavedBanner
import app.phalanx.phone.approvalCount
import app.phalanx.phone.summary
import app.phalanx.phone.tone
import app.phalanx.proposals.PaymentStage

@Composable
fun WelcomeScreen(ui: Ui) = AppScaffold("Yumitori", navigation = null, isTitleShown = false, hasTopBar = false, header = { BrandHeader() }) {
    AppCard {
        NavigationRow("Start new", "Then connect to a Dojo and invite people", AppIcons.Add) { ui.open(MainPage.Start) }
        RowDivider()
        NavigationRow("Restore from a backup", "Your share of each wallet, from your yumitori.txt or older phalanx.txt", AppIcons.Receive) { ui.open(Page.Restore) }
    }
    StatusBanner(
        "For test coins only",
        "This version makes shared wallets on Bitcoin's Testnet4, where coins are worth nothing. Personal accounts with recovery words aren't in it yet.",
        Tone.Info,
    )
    AppCard { NavigationRow("Licenses", "Free software, without any warranty", AppIcons.Document) { ui.open(Page.Licenses) } }
}

@Composable
fun StartScreen(ui: Ui) {
    var name by rememberSaveable { mutableStateOf("") }
    DetailScreen(ui, "Start new", mainAction = { PrimaryButton("Continue", { ui.actions.chooseName(name) }, enabled = name.isNotBlank()) }) {
        BodyText("The app makes a new payment code for you. Others use it to invite you, and only this phone can read what they send.")
        AppTextField(name, { name = it }, "Your name", support = "People you share your card with will see it. You can claim a PayNym later.")
    }
}

/** The most useful single thing to say about a finished wallet in the list. */
fun walletStatus(wallet: CollaborationSession, screen: Screen): Pair<String, Tone> {
    val shared = screen.payments[wallet.id]
    val payments = shared?.payments.orEmpty()
    return when {
        wallet.newPhones.isNotEmpty() -> "Someone has a new phone" to Tone.Warning
        shared?.isLinking == true -> "The others have to accept this phone" to Tone.Warning
        payments.any { it.stage == PaymentStage.ASKS_ME } -> "A payment needs your approval" to Tone.Warning
        wallet.id.value !in screen.saved -> "Backup required" to Tone.Warning
        payments.any { it.isOpen } -> "A payment is in progress" to Tone.Info
        shared?.coins == null -> (if (screen.looking == wallet.id) "Asking the Dojo" else "Not looked up yet") to Tone.Neutral
        else -> "Up to date" to Tone.Success
    }
}

/** Of the payment that waits for me, when there is only one. */
private fun openApprovals(wallet: CollaborationSession, screen: Screen): Pair<Int, Int>? {
    val payment = screen.payments[wallet.id]?.payments.orEmpty().singleOrNull { it.stage == PaymentStage.ASKS_ME } ?: return null
    return approvalCount(wallet, payment)?.let { it to payment.proposal.signers.size }
}

@Composable
fun AccountsScreen(ui: Ui) {
    val screen = ui.screen
    val finished = ui.settings.sorted(screen.finished)
    val others = screen.sessions.filterNot { it.canPay }.sortedByDescending { it.terms.createdAt }
    val coins = finished.map { screen.payments[it.id]?.coins }
    TopScreen(
        ui, "Accounts", isTitleShown = false, isFeathered = true,
        header = if (finished.isEmpty()) null else ({
            // One unknown balance makes the sum wrong.
            val all = coins.filterNotNull().takeIf { it.size == coins.size }
            BalanceHeader("Shared test coins, worth nothing", all?.let { list -> Sats(list.sumOf { it.spendable }) }, Sats(all.orEmpty().sumOf { it.pending }))
        }),
        mainAction = { PrimaryButton("Create a shared wallet", { ui.open(Page.NewWallet) }, icon = AppIcons.Add) },
    ) {
        ListeningBanner(screen, ui.actions)
        UnsavedBanner(screen, ui.actions)
        ClaimBanner(ui)
        Column {
            if (others.isNotEmpty()) {
                Section("Invitations and setup") {
                    DividedRows(others) { session ->
                        NavigationRow(session.terms.walletName, summary(session, screen), paymentCode = session.initiator.value) { ui.open(Page.Session(session.id)) }
                    }
                }
            }
            Section("Shared") {
                if (finished.isEmpty()) EmptyState(AppIcons.People, "No shared wallets yet", "Create one with people you trust, or accept an invitation. It appears here by itself.")
                ReorderableRows(finished, { it.id.value }, onMove = { id, by -> ui.change { it.moving(finished, id, by) } }) { session, modifier ->
                    val balance = screen.payments[session.id]?.coins
                    val (status, tone) = walletStatus(session, screen)
                    WalletCard(
                        session.terms.walletName, balance?.let { Sats(it.spendable) }, Sats(balance?.pending ?: 0),
                        rule(session), session.terms.participants.map { it.value }, status, tone, { ui.open(Page.Session(session.id)) }, modifier,
                        approvals = openApprovals(session, screen),
                    )
                }
            }
        }
    }
}

/** Until it is claimed, or the directory hasn't answered. Shared wallets work without one, so a wallet's own notices come first. */
@Composable
private fun ColumnScope.ClaimBanner(ui: Ui) {
    val mine = ui.screen.me?.let { ui.screen.payNyms[it.code] } ?: return
    if (mine.name != null || !mine.isComplete || ui.screen.unsaved.isNotEmpty()) return
    StatusBanner("Claim your PayNym", "It gives you a public name and picture, so others can find and invite you.", Tone.Info, action = "My PayNym", onAction = { ui.open(Page.PayNym) })
}

fun rule(session: CollaborationSession) = "${session.terms.threshold}-of-${session.terms.participants.size}"

fun plural(count: Int, noun: String) = if (count == 1) "1 $noun" else "$count ${noun}s"
