package app.phalanx.wallet

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import app.phalanx.collaboration.CollaborationState
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.QrCode
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.copyText
import app.phalanx.phone.Card
import app.phalanx.phone.Page
import app.phalanx.phone.PayNymPage
import app.phalanx.phone.PersonPage
import app.phalanx.phone.Screen
import app.phalanx.phone.detail
import app.phalanx.phone.names
import app.phalanx.phone.status
import app.phalanx.phone.summary
import app.phalanx.phone.title
import app.phalanx.proposals.PaymentStage
import app.phalanx.walletcreation.WalletProgress

enum class Group(val title: String) { ActionRequired("Action required"), InProgress("In progress"), Completed("Completed") }

/** Something about a wallet that its owner may want to open. It never names an amount, so hiding balances holds. */
class Happening(val group: Group, val title: String, val detail: String, val icon: ImageVector, val page: Page, val paymentCode: String? = null)

private const val SHOWN_TRANSACTIONS = 10

fun happenings(screen: Screen): List<Happening> = buildList {
    if (screen.unsaved.isNotEmpty()) add(Happening(Group.ActionRequired, "Backup required", names(screen.unsaved), AppIcons.Shield, Page.Backup))
    for (session in screen.sessions) {
        val name = session.terms.walletName
        val page = Page.Session(session.id)
        val progress = screen.wallets[session.id]
        val payments = screen.payments[session.id]
        when {
            session.canPay -> {
                for (person in session.newPhones.keys) add(Happening(Group.ActionRequired, "${screen.title(person, session)} has a new phone", name, AppIcons.Person, page, person.value))
                if (payments?.isLinking == true) add(Happening(Group.InProgress, "Waiting until others accept this phone", name, AppIcons.Shield, page))
            }
            session.state.isOver -> add(Happening(Group.Completed, name, summary(session, screen), AppIcons.Wallet, page, session.initiator.value))
            else -> {
                val isMyTurn = session.state == CollaborationState.AWAITING_REVIEW || progress is WalletProgress.CompareCode && progress.everyoneMatches && !session.isCodeConfirmed
                add(Happening(if (isMyTurn) Group.ActionRequired else Group.InProgress, name, summary(session, screen), AppIcons.Wallet, page, session.initiator.value))
            }
        }
        val listed = payments?.coins?.history.orEmpty()
        for (payment in payments?.payments.orEmpty()) {
            if (listed.any { it.txid == payment.proposal.txid }) continue
            val group = when (payment.stage) {
                PaymentStage.ASKS_ME -> Group.ActionRequired
                // It is sent by itself, unless something went wrong.
                PaymentStage.SIGNED -> if (payment.proposal.id in screen.sending) Group.InProgress else Group.ActionRequired
                PaymentStage.WAITING, PaymentStage.SENT -> Group.InProgress
                PaymentStage.REFUSED, PaymentStage.WITHDRAWN -> Group.Completed
            }
            add(Happening(group, "Payment from $name", status(payment, session, screen), AppIcons.Outgoing, Page.Payment(session.id, payment.proposal.id), payment.proposal.proposer))
        }
    }
    val events = screen.finished.flatMap { session -> screen.payments[session.id]?.coins?.history.orEmpty().map { session to it } }
    for ((session, event) in events.sortedWith(compareBy({ it.second.block != null }, { -it.second.time })).take(SHOWN_TRANSACTIONS)) {
        val isIncoming = event.sats > 0
        add(
            Happening(
                if (event.block == null) Group.InProgress else Group.Completed,
                if (isIncoming) "Received in ${session.terms.walletName}" else "Sent from ${session.terms.walletName}",
                if (event.block == null) "Waiting for a block" else "In block ${event.block}",
                if (isIncoming) AppIcons.Incoming else AppIcons.Outgoing, MainPage.Transaction(session.id, event.txid),
            ),
        )
    }
}

@Composable
fun ActivityScreen(ui: Ui) = TopScreen(ui, "Activity") {
    val all = happenings(ui.screen)
    if (all.isEmpty()) EmptyState(AppIcons.Activity, "Nothing yet", "Invitations, payments and reminders appear here.")
    Column {
        for (group in Group.entries) {
            val rows = all.filter { it.group == group }
            if (rows.isNotEmpty()) Section(group.title) {
                DividedRows(rows) { NavigationRow(it.title, it.detail, it.icon, it.paymentCode) { ui.open(it.page) } }
            }
        }
    }
}

@Composable
fun PayNymsScreen(ui: Ui) = TopScreen(
    ui, "PayNyms", mainAction = { PrimaryButton("Add a person", { ui.open(Page.AddPerson) }, icon = AppIcons.Add) },
) {
    val screen = ui.screen
    val me = screen.me ?: return@TopScreen
    AppCard {
        NavigationRow(screen.payNyms[me.code]?.name ?: "My PayNym", if (screen.payNyms[me.code]?.name == null) "Not claimed. Gives you a public name and picture" else "Your payment code and QR", paymentCode = me.code) { ui.open(Page.PayNym) }
        RowDivider()
        NavigationRow("My card", "Send it to people, so that they can invite you", AppIcons.Share) { ui.open(Page.MyCard) }
    }
    Section("People") {
        val followed = screen.follows.map { it.code }.toSet()
        if (screen.contacts.isEmpty()) EmptyState(AppIcons.People, "Nobody yet", "Add the people you want to share a wallet with, or follow them with your PayNym.")
        DividedRows(screen.contacts) { person ->
            NavigationRow(person.name, screen.detail(person) + if (person.code in followed) " · Following" else "", paymentCode = person.code) { ui.open(Page.Person(person)) }
        }
    }
}

@Composable
fun MyPayNymScreen(ui: Ui) = DetailScreen(ui, "My PayNym") {
    val context = LocalContext.current
    val me = ui.screen.me ?: return@DetailScreen
    PayNymPage(ui.screen, ui.actions)
    QrCode(me.code, "QR code of your payment code", Modifier.align(Alignment.CenterHorizontally))
    SecondaryButton("Copy payment code", { copyText(context, "Payment code", me.code) }, icon = AppIcons.Copy)
}

@Composable
fun PersonScreen(ui: Ui, card: Card) = DetailScreen(ui, ui.screen.contacts.find { it.code == card.code }?.name ?: card.name) {
    PersonPage(card, ui.screen, ui.actions)
    val shared = ui.screen.finished.filter { session -> session.others.any { it.value == card.code } }
    Section("Shared wallets") {
        if (shared.isEmpty()) DetailRow("None", "Create one to share it")
        DividedRows(shared) { NavigationRow(it.terms.walletName, rule(it), AppIcons.Wallet) { ui.open(Page.Session(it.id)) } }
    }
}
