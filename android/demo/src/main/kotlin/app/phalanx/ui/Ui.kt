package app.phalanx.ui

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import app.phalanx.Route
import app.phalanx.designsystem.AmountDisplay
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.MenuButton
import app.phalanx.designsystem.NetworkIndicator
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.DemoAction
import app.phalanx.model.DemoState
import app.phalanx.model.MemberDecision
import app.phalanx.model.MemberState
import app.phalanx.model.Proposal
import app.phalanx.model.ProposalStage
import app.phalanx.model.Transaction
import app.phalanx.model.Wallet
import app.phalanx.model.WalletStage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Everything a screen needs: what to show, and where its taps go. */
class Ui(
    val state: DemoState,
    val now: Long,
    val act: (DemoAction) -> Unit,
    val go: (Route) -> Unit,
    /** Opens a screen in place of this one, so Back skips it. */
    val replace: (Route) -> Unit,
    /** Opens a screen with nothing behind it. */
    val restart: (Route) -> Unit,
    val back: () -> Unit,
    val openMenu: () -> Unit,
)

fun amountDisplay(state: DemoState) =
    AmountDisplay(state.settings.hideBalances, state.settings.denomination, state.network.bitcoin)

@Composable
fun Screen(ui: Ui, route: Route) = when (route) {
    Route.Welcome -> WelcomeScreen(ui)
    Route.OnboardingNetwork -> OnboardingNetworkScreen(ui)
    Route.RestoreWallet -> RestoreWalletScreen(ui)
    is Route.SecureApp -> SecureAppScreen(ui, route.path)
    is Route.EnterRecovery -> EnterRecoveryScreen(ui, route.path)
    is Route.RestoreSummary -> RestoreSummaryScreen(ui, route.path)
    is Route.RecoveryWords -> RecoveryWordsScreen(ui, route.isOnboarding)
    is Route.Passphrase -> PassphraseScreen(ui, route.isOnboarding)
    is Route.ChooseDojo -> ChooseDojoScreen(ui, route.path)
    is Route.AccountsFound -> AccountsFoundScreen(ui, route.path)
    Route.ClaimPayNym -> ClaimPayNymScreen(ui)
    Route.AddAccount -> AddAccountScreen(ui)
    Route.Backup -> BackupScreen(ui)
    Route.Wallets -> WalletsScreen(ui)
    Route.Activity -> ActivityScreen(ui)
    Route.PayNyms -> PayNymsScreen(ui)
    Route.Network -> NetworkScreen(ui)
    Route.Settings -> SettingsScreen(ui)
    is Route.WalletDetail -> WithWallet(ui, route.id) { WalletDetailScreen(ui, it, route.tab) }
    is Route.WalletMembers -> WithWallet(ui, route.id) { WalletMembersScreen(ui, it) }
    is Route.WalletInfo -> WithWallet(ui, route.id) { WalletInfoScreen(ui, it) }
    is Route.WalletSetup -> WithWallet(ui, route.id) { WalletSetupScreen(ui, it) }
    is Route.TransactionDetail -> WithWallet(ui, route.walletId) { wallet ->
        val transaction = wallet.transactions.find { it.id == route.id }
        if (transaction == null) Missing(ui) else TransactionScreen(ui, wallet, transaction)
    }
    is Route.Receive -> WithWallet(ui, route.walletId) { ReceiveScreen(ui, it) }
    is Route.Send -> WithWallet(ui, route.walletId) { SendScreen(ui, it) }
    is Route.CoinDetail -> WithWallet(ui, route.walletId) { wallet ->
        val coin = wallet.coins.find { it.id == route.coinId }
        if (coin == null) Missing(ui) else CoinDetailScreen(ui, wallet, coin)
    }
    is Route.ProposalReview -> WithProposal(ui, route.id) { proposal, wallet ->
        ProposalScreen(ui, proposal, wallet)
    }
    is Route.ProposalTransaction -> WithProposal(ui, route.id) { proposal, wallet ->
        ProposalTransactionScreen(ui, proposal, wallet)
    }
    Route.CreateWallet -> CreateWalletScreen(ui)
    Route.JoinWallet -> JoinWalletScreen(ui)
    is Route.InvitationReview -> {
        val invitation = ui.state.invitations.find { it.id == route.id }
        if (invitation == null) Missing(ui) else InvitationScreen(ui, invitation)
    }
    Route.MyPayNym -> MyPayNymScreen(ui)
    is Route.ContactDetail -> {
        val contact = ui.state.contact(route.id)
        if (contact == null) Missing(ui) else ContactScreen(ui, contact)
    }
    Route.DemoScenarios -> ScenariosScreen(ui)
    Route.Licenses -> LicensesScreen(ui)
}

@Composable
private fun WithWallet(ui: Ui, id: String, content: @Composable (Wallet) -> Unit) {
    val wallet = ui.state.wallet(id)
    if (wallet == null) Missing(ui) else content(wallet)
}

@Composable
private fun WithProposal(ui: Ui, id: String, content: @Composable (Proposal, Wallet) -> Unit) {
    val proposal = ui.state.proposal(id)
    val wallet = proposal?.let { ui.state.wallet(it.walletId) }
    if (proposal == null || wallet == null) Missing(ui) else content(proposal, wallet)
}

@Composable
private fun Missing(ui: Ui) = DetailScreen(ui, "Not found") {
    EmptyState(AppIcons.Info, "This is no longer here", "It was removed, or the demo started over.")
}

/** A menu destination, with the menu and the network one tap away. */
@Composable
fun TopScreen(
    ui: Ui,
    title: String,
    isTitleShown: Boolean = true,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    mainAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AppScaffold(
    title,
    navigation = { MenuButton(ui.openMenu) },
    isTitleShown = isTitleShown,
    header = header,
    mainAction = mainAction,
    actions = { NetworkIndicator(ui.state.network.isOnline) { ui.go(Route.Network) } },
) {
    OfflineBanner(ui)
    content()
}

@Composable
fun DetailScreen(
    ui: Ui,
    title: String,
    onBack: () -> Unit = ui.back,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    mainAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AppScaffold(
    title,
    navigation = { IconAction(AppIcons.Back, "Back", onBack) },
    header = header,
    bottomBar = bottomBar,
    mainAction = mainAction,
    content = content,
)

@Composable
fun OfflineBanner(ui: Ui) {
    if (ui.state.network.isOnline || !ui.state.isSetUp) return
    StatusBanner(
        "You're offline",
        "Balances are from ${ago(ui.state.network.lastSync, ui.now)}. Payments and proposals wait until you reconnect.",
        Tone.Warning,
    )
}

fun dateTime(millis: Long): String =
    DateTimeFormatter.ofPattern("d MMM yyyy, HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))

fun date(millis: Long): String =
    DateTimeFormatter.ofPattern("d MMM yyyy").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))

fun time(millis: Long): String =
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis))

fun ago(millis: Long, now: Long): String {
    val minutes = (now - millis).coerceAtLeast(0) / 60_000
    fun of(count: Long, unit: String) = if (count == 1L) "1 $unit ago" else "$count ${unit}s ago"
    return when {
        minutes < 1 -> "just now"
        minutes < 60 -> of(minutes, "minute")
        minutes < 24 * 60 -> of(minutes / 60, "hour")
        else -> of(minutes / (24 * 60), "day")
    }
}

fun plural(count: Int, noun: String) = if (count == 1) "1 $noun" else "$count ${noun}s"

/** The most useful single thing to say about an account in a list. */
fun walletStatus(state: DemoState, wallet: Wallet): Pair<String, Tone> {
    val needsYou = state.proposalsFor(wallet.id).count { it.needsYou }
    val open = state.proposalsFor(wallet.id).count { it.stage.isOpen }
    return when {
        wallet.hasDecline && wallet.stage != WalletStage.Ready -> "Setup stopped" to Tone.Error
        !wallet.isSpendable -> "Kept, not spendable" to Tone.Info
        wallet.stage == WalletStage.NeedsBackup -> "New backup required" to Tone.Warning
        wallet.stage != WalletStage.Ready -> "Setting up" to Tone.Neutral
        needsYou > 0 -> "${plural(needsYou, "proposal")} to review" to Tone.Warning
        !state.network.isOnline -> "Not synced" to Tone.Warning
        open > 0 -> "${plural(open, "proposal")} in progress" to Tone.Info
        else -> "Up to date" to Tone.Success
    }
}

fun proposalStatus(proposal: Proposal, wallet: Wallet): Pair<String, Tone> {
    val required = wallet.threshold.required
    return when (proposal.stage) {
        ProposalStage.AwaitingApproval ->
            if (proposal.needsYou) "Needs your review" to Tone.Warning
            else "${proposal.approvals} of $required approvals" to Tone.Neutral
        ProposalStage.CollectingSignatures -> "${proposal.signatures} of $required signatures" to Tone.Info
        ProposalStage.Finalized -> "Signed, not broadcast yet" to Tone.Info
        ProposalStage.Broadcast -> "Broadcast, waiting for a block" to Tone.Warning
        ProposalStage.Confirmed -> "Confirmed" to Tone.Success
        ProposalStage.Rejected -> "Declined" to Tone.Error
        ProposalStage.Cancelled -> "Cancelled" to Tone.Neutral
        ProposalStage.Expired -> "Expired" to Tone.Neutral
    }
}

fun transactionStatus(transaction: Transaction): Pair<String, Tone> =
    if (transaction.isConfirmed) plural(transaction.confirmations, "confirmation") to Tone.Success
    else "Waiting for a block" to Tone.Warning

fun memberStatus(state: MemberState): Pair<String, Tone> = when (state) {
    MemberState.Ready -> "Ready" to Tone.Success
    MemberState.Waiting -> "Waiting for a reply" to Tone.Neutral
    MemberState.Offline -> "Offline" to Tone.Warning
    MemberState.Declined -> "Declined" to Tone.Error
}

fun decisionStatus(decision: MemberDecision): Pair<String, Tone> = when (decision) {
    MemberDecision.Waiting -> "No answer yet" to Tone.Neutral
    MemberDecision.Approved -> "Approved, not signed" to Tone.Info
    MemberDecision.Signed -> "Signed (simulated)" to Tone.Success
    MemberDecision.Rejected -> "Rejected" to Tone.Error
}

/** Copies only when asked. Android 13 and later keep the text out of the clipboard preview. */
fun copyText(context: Context, label: String, text: String) {
    val clip = ClipData.newPlainText(label, text)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        clip.description.extras = PersistableBundle().apply {
            putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
        }
    }
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
}

fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, null))
}
