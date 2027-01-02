package app.phalanx.wallet

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.TransportState
import app.phalanx.designsystem.AppBottomBar
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTabs
import app.phalanx.designsystem.BalanceHeader
import app.phalanx.designsystem.BarItem
import app.phalanx.designsystem.BitcoinAddress
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ButtonPair
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PepehashGroup
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.ProposalCard
import app.phalanx.designsystem.QrCode
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.ShotPicture
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.StatusLabel
import app.phalanx.designsystem.TabItem
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.TransactionRow
import app.phalanx.designsystem.UtxoRow
import app.phalanx.designsystem.copyText
import app.phalanx.model.Sats
import app.phalanx.phone.Card
import app.phalanx.phone.DeleteWallet
import app.phalanx.phone.Page
import app.phalanx.phone.PhonesSection
import app.phalanx.phone.Screen
import app.phalanx.phone.SessionPage
import app.phalanx.phone.detail
import app.phalanx.phone.relayLabel
import app.phalanx.phone.status
import app.phalanx.phone.title
import app.phalanx.phone.tone
import app.phalanx.phone.withNames
import app.phalanx.proposals.Coins
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.SharedPayment
import app.phalanx.proposals.SharedWallet
import app.phalanx.proposals.WalletEvent
import app.phalanx.signer.Chain
import app.phalanx.walletcreation.WalletProgress
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private enum class Tab { History, Coins, Manage }

enum class WalletPart { Receive, History, Send }

/** Moves between a wallet's three pages. History stays underneath, so Back always returns to it. */
@Composable
fun WalletBar(ui: Ui, id: Page.Session, part: WalletPart) {
    fun open(page: Page) {
        if (part != WalletPart.History) ui.actions.back()
        ui.open(page)
    }
    AppBottomBar(
        listOf(
            BarItem("Receive", AppIcons.Receive) { if (part != WalletPart.Receive) open(MainPage.Receive(id.id)) },
            BarItem("History", AppIcons.List) { if (part != WalletPart.History) ui.actions.back() },
            BarItem("Send", AppIcons.Send) { if (part != WalletPart.Send) open(Page.NewPayment(id.id)) },
        ),
        part.ordinal,
    )
}

/** Not in a block yet, except for change that comes from the wallet itself. */
val Coins.pending get() = total - spendable

/** Its coins are taken, and it may still be sent. */
val SharedPayment.isOpen get() = stage in setOf(PaymentStage.ASKS_ME, PaymentStage.WAITING, PaymentStage.SIGNED)

private fun format(seconds: Long, pattern: String) = DateTimeFormatter.ofPattern(pattern).withZone(ZoneId.systemDefault()).format(Instant.ofEpochSecond(seconds))

@Composable
fun WalletScreen(ui: Ui, session: CollaborationSession) {
    val screen = ui.screen
    if (!session.canPay || screen.wallets[session.id] !is WalletProgress.Made) {
        DetailScreen(ui, "Shared wallet") { SessionPage(session, screen, ui.actions) }
        return
    }
    val wallet = screen.payments[session.id] ?: SharedWallet()
    val coins = wallet.coins
    var tab by rememberSaveable { mutableStateOf(Tab.History) }
    DetailScreen(
        ui, session.terms.walletName,
        header = {
            BalanceHeader("${session.terms.threshold} of ${session.terms.participants.size} people must approve", coins?.let { Sats(it.spendable) }, Sats(coins?.pending ?: 0))
            PepehashGroup(session.terms.participants.map { it.value }, 40.dp, Modifier.padding(bottom = 12.dp))
            AppTabs(Tab.entries.map { TabItem(it.name) { tab = it } }, tab.ordinal)
        },
        bottomBar = { WalletBar(ui, Page.Session(session.id), WalletPart.History) },
    ) {
        Notices(ui, session, wallet)
        when (tab) {
            Tab.History -> History(ui, session, wallet)
            Tab.Coins -> CoinList(ui, session, wallet)
            Tab.Manage -> Column {
                Section("People and backup") {
                    NavigationRow("Participants", "${session.terms.participants.size} people", AppIcons.People) { ui.open(MainPage.Participants(session.id)) }
                    RowDivider()
                    val backup = when {
                        session.id.value !in screen.saved -> "Not in your last backup"
                        session in screen.unsaved -> "Out of date. Someone has a new phone"
                        else -> "In your last backup"
                    }
                    NavigationRow("Backup", backup, AppIcons.Shield) { ui.open(Page.Backup) }
                }
                Section("Wallet") {
                    NavigationRow("Details", "Approval rule, network and public descriptor", AppIcons.Document) { ui.open(MainPage.Details(session.id)) }
                    session.terms.relay?.let { relay ->
                        RowDivider()
                        NavigationRow("Soroban", "${relayLabel(relay)} · Carries this wallet's messages", AppIcons.Network) { ui.open(Page.Relay(session.id)) }
                    }
                }
            }
        }
    }
}

/** What someone has to know or do before they rely on this wallet. */
@Composable
private fun ColumnScope.Notices(ui: Ui, session: CollaborationSession, wallet: SharedWallet) {
    val screen = ui.screen
    val coins = wallet.coins
    val relay = session.terms.relay
    if (screen.isListening && relay != null && screen.connections[relay] == TransportState.ERROR) {
        StatusBanner("This wallet's Soroban doesn't answer", "Its messages wait until ${relayLabel(relay)} is back. Your choice of Dojo doesn't change that.", Tone.Warning)
    }
    wallet.problem?.let { StatusBanner("Something to know", screen.withNames(it, session), Tone.Warning) }
    if (coins?.missesPast == true) {
        StatusBanner(
            "This balance may be too low", "The wallet was paid before at addresses where this Dojo knows of nothing. Try another Dojo before you rely on it.",
            Tone.Warning, action = "Choose a Dojo", onAction = { ui.open(Page.Dojo) },
        )
    }
    if (session.id.value !in screen.saved) {
        StatusBanner("Backup required", "If this phone is lost, your share of this wallet is gone. The wallet can receive once you have a backup.", Tone.Warning, action = "Back up", onAction = { ui.open(Page.Backup) })
    }
    PhonesSection(session, screen, ui.actions)
    if (coins == null) {
        if (screen.looking == session.id) LoadingState(screen.waiting("Asking the Dojo"))
        else SecondaryButton("Look up the coins", { ui.actions.lookUp(session.id) }, enabled = screen.looking == null)
    }
}

/** What still needs something to happen comes first, then finished payments by day. */
@Composable
private fun History(ui: Ui, session: CollaborationSession, wallet: SharedWallet) = Column {
    val screen = ui.screen
    val events = wallet.coins?.history.orEmpty()
    val listed = events.map { it.txid }.toSet()
    // Once the Dojo lists a payment, that says more than this phone knows.
    val (open, ended) = wallet.payments.filter { it.proposal.txid !in listed || it.isOpen }.partition { it.isOpen || it.stage == PaymentStage.SENT }

    @Composable
    fun Payments(payments: List<SharedPayment>) = DividedRows(payments) { payment ->
        val proposer = ParticipantId(payment.proposal.proposer)
        ProposalCard(
            "Payment", screen.title(proposer, session), proposer.value, Sats(payment.leaving),
            status(payment, session, screen), payment.stage.tone(),
        ) { ui.open(Page.Payment(session.id, payment.proposal.id)) }
    }

    @Composable
    fun Events(list: List<WalletEvent>) = DividedRows(list) { event ->
        val (text, tone) = status(event)
        TransactionRow(label(event, session, wallet, screen), Sats(event.sats), format(event.time, "HH:mm"), text, tone) { ui.open(MainPage.Transaction(session.id, event.txid)) }
    }

    if (open.isNotEmpty()) Section("Open payments", color = AppColors.Warning) { Payments(open) }
    val (confirmed, pending) = events.partition { it.block != null }
    if (pending.isNotEmpty()) Section("Pending", color = AppColors.Warning) { Events(pending) }
    for ((day, list) in confirmed.groupBy { format(it.time, "d MMM yyyy") }) Section(day, color = AppColors.TextSecondary) { Events(list) }
    if (wallet.coins != null && events.isEmpty()) EmptyState(AppIcons.Clock, "No transactions yet", "This Dojo knows of no payment to this wallet. If you expected one, another Dojo may find it.")
    if (wallet.coins?.missesHistory == true) BodyText("The Dojo left out some transactions, so this list isn't complete. The balance doesn't depend on it.", Modifier.padding(top = 16.dp))
    if (ended.isNotEmpty()) Section("Never sent", color = AppColors.TextSecondary) { Payments(ended) }
}

val SharedPayment.leaving get() = paid + proposal.feeSats.toLong()

private fun status(event: WalletEvent): Pair<String, Tone> = if (event.block == null) "Waiting for a block" to Tone.Warning else "In block ${event.block}" to Tone.Success

private fun paymentOf(event: WalletEvent, wallet: SharedWallet) = wallet.payments.find { it.proposal.txid == event.txid }

private fun label(event: WalletEvent, session: CollaborationSession, wallet: SharedWallet, screen: Screen) =
    paymentOf(event, wallet)?.let { "Proposed by ${screen.title(ParticipantId(it.proposal.proposer), session).replace("You", "you")}" }.orEmpty()

@Composable
private fun CoinList(ui: Ui, session: CollaborationSession, wallet: SharedWallet) {
    val coins = wallet.coins ?: return
    val taken = wallet.payments.filter { it.isOpen }.flatMap { it.proposal.coins }.map { it.txid to it.vout }.toSet()
    BodyText("Each payment that the wallet received is a separate coin.", Modifier.padding(top = 16.dp))
    AppCard {
        if (coins.list.isEmpty()) EmptyState(AppIcons.Coins, "No coins yet", "They appear here once someone pays this wallet.")
        DividedRows(coins.list.sortedByDescending { it.coin.sats }) { (coin, confirmations) ->
            val (text, tone) = when {
                coin.txid to coin.vout in taken -> "Held by an open payment" to Tone.Warning
                confirmations == 0 -> "Waiting for a block" to Tone.Warning
                else -> plural(confirmations, "confirmation") to Tone.Success
            }
            UtxoRow(if (coin.chain == Chain.CHANGE) "Change" else "Received", Sats(coin.sats.toLong()), null, text, tone) { ui.open(MainPage.Transaction(session.id, coin.txid)) }
        }
    }
}

@Composable
fun ReceiveScreen(ui: Ui, session: CollaborationSession) = DetailScreen(
    ui, session.terms.walletName, bottomBar = { WalletBar(ui, Page.Session(session.id), WalletPart.Receive) },
) {
    val made = ui.screen.wallets[session.id] as? WalletProgress.Made ?: return@DetailScreen
    if (session.id.value !in ui.screen.saved) {
        EmptyState(AppIcons.Shield, "Make a backup first", "Coins that arrive before you have one could be lost together with this phone.")
        PrimaryButton("Back up", { ui.open(Page.Backup) })
        return@DetailScreen
    }
    val context = LocalContext.current
    val coins = ui.screen.payments[session.id]?.coins
    val address = coins?.receiveAddress ?: made.address
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        BodyText("Shared wallet, ${rule(session)}. Testnet address ${coins?.nextReceive ?: 0u}")
        QrCode(address, "QR code of the address")
        BitcoinAddress(address, textAlign = TextAlign.Center)
        StatusLabel("Only for Testnet4 coins. Real Bitcoin sent here is lost.", Tone.Warning)
    }
    ButtonPair(
        { SecondaryButton("Copy", { copyText(context, "Testnet address", address) }, it, icon = AppIcons.Copy) },
        { SecondaryButton("Share", { ui.actions.share(address) }, it, icon = AppIcons.Share) },
    )
    if (coins == null) StatusBanner("This address may have been used", "The wallet's coins aren't looked up yet. Once they are, a new address appears here. Wait for that if you can, because a Dojo can be late with payments to an address that it hasn't heard of.", Tone.Info)
    BodyText("Everyone in the wallet sees the same address while nobody has paid it. Compare it with someone before a large payment. After each payment you get a new one.")
}

@Composable
fun TransactionScreen(ui: Ui, session: CollaborationSession, event: WalletEvent) = DetailScreen(
    ui, if (event.sats > 0) "Received" else "Sent",
    header = {
        BalanceHeader(if (event.sats > 0) "Added to ${session.terms.walletName}" else "Left ${session.terms.walletName}, fee included", Sats(event.sats), Sats.Zero)
        if (event.sats < 0) ShotPicture(session.terms.threshold, isInBlock = event.block != null)
    },
) {
    val context = LocalContext.current
    val (text, tone) = status(event)
    if (event.sats < 0) {
        if (event.block == null) StatusBanner("Sent, waiting for a block", "It can take an hour or more.", Tone.Pending) else StatusBanner(text, null, tone)
    }
    AppCard {
        if (event.sats > 0) {
            DetailRow("Status") { StatusLabel(text, tone) }
            RowDivider()
        }
        DetailRow("Time", format(event.time, "d MMM yyyy, HH:mm"))
        RowDivider()
        DetailRow("Transaction ID", event.txid, technical = true)
    }
    ui.screen.payments[session.id]?.let { paymentOf(event, it) }?.let { payment ->
        AppCard { NavigationRow("Open the payment", "Where it went, and who approved it", AppIcons.Document) { ui.open(Page.Payment(session.id, payment.proposal.id)) } }
    }
    SecondaryButton("Copy the transaction ID", { copyText(context, "Transaction ID", event.txid) }, icon = AppIcons.Copy)
}

@Composable
fun ParticipantsScreen(ui: Ui, session: CollaborationSession) = DetailScreen(ui, "Participants") {
    val screen = ui.screen
    val needed = session.terms.threshold
    val count = session.terms.participants.size
    BodyText("Any $needed of these $count people can approve a payment from ${session.terms.walletName}.")
    AppCard {
        DividedRows(session.terms.participants) { person ->
            val (text, tone) = status(person, session)
            ParticipantRow(
                screen.title(person, session), person.value, screen.detail(person.value, session), text, tone,
                onClick = if (person == session.self) null else ({ ui.open(Page.Person(screen.contacts.find { it.code == person.value } ?: Card(screen.title(person, session), person.value))) }),
            )
        }
    }
    StatusBanner("Losing people can lock the wallet", "If fewer than $needed shares or backups survive, nobody can recover the coins. Members can't be replaced yet.", Tone.Info)
}

@Composable
fun DetailsScreen(ui: Ui, session: CollaborationSession) = DetailScreen(ui, "Wallet details") {
    val context = LocalContext.current
    AppCard {
        DetailRow("Name", session.terms.walletName)
        RowDivider()
        DetailRow("Approval", "${rule(session)}, set when the wallet was made")
        RowDivider()
        DetailRow("Network", "Testnet4")
        RowDivider()
        DetailRow("Address type", "Taproot (P2TR)")
        RowDivider()
        DetailRow("Made", format(session.terms.createdAt / 1000, "d MMM yyyy, HH:mm"))
        RowDivider()
        DetailRow("Invited by", ui.screen.title(session.initiator, session))
    }
    (ui.screen.wallets[session.id] as? WalletProgress.Made)?.let { made ->
        Section("Public descriptor") { DetailRow("For other software", made.descriptor, technical = true) }
        BodyText("With it, other software can watch the wallet's coins, but not spend them. Whoever has it sees every payment.")
        SecondaryButton("Copy the descriptor", { copyText(context, "Descriptor", made.descriptor) }, icon = AppIcons.Copy)
    }
    DeleteWallet(session, isSaved = session.id.value in ui.screen.saved, ui.actions)
}
