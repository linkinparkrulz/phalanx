package app.phalanx.messagingtest

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.collaboration.CollaborationError
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.CollaborationState.AWAITING_PARTICIPANTS
import app.phalanx.collaboration.CollaborationState.AWAITING_REVIEW
import app.phalanx.collaboration.CollaborationState.CANCELLED
import app.phalanx.collaboration.CollaborationState.COMPLETED
import app.phalanx.collaboration.CollaborationState.DECLINED
import app.phalanx.collaboration.CollaborationState.EXPIRED
import app.phalanx.collaboration.CollaborationState.FAILED
import app.phalanx.collaboration.CollaborationState.INVITING
import app.phalanx.collaboration.CollaborationState.IN_PROGRESS
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ButtonPair
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.TorState
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer
import app.phalanx.proposals.PaymentStage
import app.phalanx.walletcreation.WalletProgress
import java.text.DateFormat
import java.util.Date

const val NOTICE = "Testnet4 test · Never send real Bitcoin"

class Actions(
    val open: (Page) -> Unit = {},
    val back: () -> Unit = {},
    val chooseName: (String) -> Unit = {},
    val addPerson: (String) -> Unit = {},
    val useRelay: (String) -> Unit = {},
    val findServers: () -> Unit = {},
    val useDojo: (String) -> Unit = {},
    val listen: (Boolean) -> Unit = {},
    val createWallet: (String, Int, List<String>) -> Unit = { _, _, _ -> },
    val accept: (SessionId) -> Unit = {},
    val decline: (SessionId) -> Unit = {},
    val cancel: (SessionId) -> Unit = {},
    val confirmCode: (SessionId, String) -> Unit = { _, _ -> },
    val codeIsDifferent: (SessionId) -> Unit = {},
    val lookUp: (SessionId) -> Unit = {},
    val prepare: (SessionId, Draft) -> Unit = { _, _ -> },
    val propose: (SessionId, Offer) -> Unit = { _, _ -> },
    val approve: (SessionId, String) -> Unit = { _, _ -> },
    val refuse: (SessionId, String) -> Unit = { _, _ -> },
    val withdraw: (SessionId, String) -> Unit = { _, _ -> },
    val send: (SessionId, String) -> Unit = { _, _ -> },
    val forget: (SessionId, String) -> Unit = { _, _ -> },
    val delete: (SessionId) -> Unit = {},
    val share: (String) -> Unit = {},
    val acceptPhone: (SessionId, String, String) -> Unit = { _, _, _ -> },
    val makeBackup: (String?) -> Unit = {},
    val saveBackup: () -> Unit = {},
    val openBackup: () -> Unit = {},
    val restore: (String) -> Unit = {},
) {
    constructor(phone: Phone, share: (String) -> Unit, saveBackup: () -> Unit, openBackup: () -> Unit) : this(
        phone::open, phone::back, phone::chooseName, phone::addPerson, phone::useRelay, phone::findServers, phone::useDojo, phone::listen,
        phone::createWallet, phone::accept, phone::decline, phone::cancel, phone::confirmCode, phone::codeIsDifferent, phone::lookUp,
        phone::prepare, phone::propose, phone::approve, phone::refuse, phone::withdraw, phone::send, phone::forget, phone::delete, share,
        phone::acceptPhone, phone::makeBackup, saveBackup, openBackup, phone::restore,
    )
}

@Composable
fun TestApp(screen: Screen, actions: Actions) = when (val page = screen.page) {
    Page.Opening -> Start(screen) { if (screen.problem == null) LoadingState("Opening") }
    Page.Name -> Start(screen) { NamePage(actions) }
    Page.Home -> HomePage(screen, actions)
    Page.MyCard -> Inner("My card", screen, actions) { MyCardPage(screen, actions) }
    Page.AddPerson -> Inner("Add a person", screen, actions) { AddPersonPage(actions) }
    is Page.Relay -> Inner("Choose a Soroban", screen, actions) { RelayPage(page.wallet, screen, actions) }
    Page.Dojo -> if (screen.isSetUp) Inner("Choose a Dojo", screen, actions) { DojoPage(screen, actions) } else Start(screen, "Connect to a Dojo") { DojoPage(screen, actions) }
    Page.NewWallet -> Inner("New collaborative wallet", screen, actions) { NewWalletPage(screen, actions) }
    is Page.Session -> Inner("Collaborative wallet", screen, actions) {
        screen.sessions.find { it.id == page.id }?.let { SessionPage(it, screen, actions) }
    }
    is Page.NewPayment -> Inner("New payment", screen, actions) {
        screen.sessions.find { it.id == page.id }?.let { NewPaymentPage(it, page.draft, screen, actions) }
    }
    is Page.Review -> Inner("Check the payment", screen, actions) {
        screen.sessions.find { it.id == page.id }?.let { ReviewPage(it, page.offer, screen, actions) }
    }
    is Page.Payment -> Inner("Payment", screen, actions) {
        val session = screen.sessions.find { it.id == page.id }
        val payment = screen.payments[page.id]?.payments?.find { it.proposal.id == page.proposal }
        if (session != null && payment != null) PaymentPage(session, payment, screen, actions) else BodyText("This payment isn't on this phone any more.")
    }
    Page.Backup -> Inner("Backup", screen, actions) { BackupPage(screen, actions) }
    Page.Restore -> Inner("Restore from a backup", screen, actions) { RestorePage(screen, actions) }
    Page.Licenses -> Inner("Licenses", screen, actions) { LicensesPage(actions) }
    is Page.License -> Inner("License", screen, actions) { LicensePage(page.index) }
}

@Composable
private fun Start(screen: Screen, title: String = "Phalanx messages test", content: @Composable ColumnScope.() -> Unit) = AppScaffold(title, navigation = null) {
    Problem(screen)
    content()
}

@Composable
private fun Inner(title: String, screen: Screen, actions: Actions, content: @Composable ColumnScope.() -> Unit) =
    AppScaffold(title, navigation = { IconAction(AppIcons.Back, "Back", actions.back) }) {
        Problem(screen)
        content()
    }

@Composable
private fun Problem(screen: Screen) {
    screen.problem?.let { StatusBanner("That didn't work", it, Tone.Error) }
}

@Composable
private fun ColumnScope.NamePage(actions: Actions) {
    BodyText(
        "This app tests how phones make a shared wallet and pay from it together, with encrypted messages through a Soroban " +
            "over Tor. It makes a new payment code just for this test, and wallets for Testnet4 only.",
    )
    var name by rememberSaveable { mutableStateOf("") }
    AppTextField(name, { name = it }, "Your name", support = "People you share your card with will see it. For example: Alice.")
    PrimaryButton("Create test identity", { actions.chooseName(name) }, enabled = name.isNotBlank())
    SecondaryButton("Restore from a backup", { actions.open(Page.Restore) })
    LicensesRow(actions)
}

@Composable
private fun HomePage(screen: Screen, actions: Actions) = AppScaffold("Phalanx messages test", navigation = null) {
    Problem(screen)
    val me = screen.me ?: return@AppScaffold
    UnsavedBanner(screen, actions)
    Section("This phone") {
        NavigationRow(me.name, "${short(me.code)} · Show my card", paymentCode = me.code) { actions.open(Page.MyCard) }
        NavigationRow("Dojo", screen.dojo ?: "Not chosen yet. Choose one to see coins and to send", icon = AppIcons.Coins) { actions.open(Page.Dojo) }
        val relay = me.relay?.let(::relayLabel) ?: "Not chosen yet"
        val whose = if (screen.isRelayBorrowed) "Not your Dojo's" else "For messages"
        NavigationRow("Soroban", "$relay · $whose", icon = AppIcons.Network) { actions.open(Page.Relay()) }
        ToggleRow("Messages", listeningText(screen), screen.isListening, actions.listen)
        NavigationRow("Backup", backupText(screen), icon = AppIcons.Lock) { actions.open(Page.Backup) }
    }
    if (screen.sessions.isNotEmpty()) {
        Section("Shared wallets") {
            for (session in screen.sessions) {
                NavigationRow(session.terms.walletName, summary(session, screen), paymentCode = session.initiator.value) {
                    actions.open(Page.Session(session.id))
                }
            }
        }
    }
    Section("People") {
        for (person in screen.people) {
            val hint = if (person.relay == null) " · Their card is from before they chose a Dojo. Ask for a new one" else ""
            NavigationRow(person.name, short(person.code) + hint, paymentCode = person.code) { actions.open(Page.NewWallet) }
        }
        NavigationRow("Add a person", "Paste the card that their phone shares", icon = AppIcons.Add) { actions.open(Page.AddPerson) }
    }
    if (screen.people.isNotEmpty()) PrimaryButton("Create collaborative wallet", { actions.open(Page.NewWallet) })
    LicensesRow(actions)
}

/** Only when something is wrong. */
@Composable
internal fun ListeningBanner(screen: Screen, actions: Actions) {
    if (!screen.isListening) {
        StatusBanner("Messages are off", "Nothing is sent or received until you turn them on.", Tone.Warning, action = "Turn on", onAction = { actions.listen(true) })
    } else if (screen.listeningProblem != null) {
        StatusBanner("Messages don't get through", "${screen.listeningProblem} Trying again.", Tone.Warning)
    }
}

private fun listeningText(screen: Screen) = when {
    !screen.isListening -> "Off. Invitations and payments don't arrive until you turn it on"
    screen.listeningProblem != null -> "${screen.listeningProblem} Trying again"
    screen.tor is TorState.Starting -> "Connecting to Tor, ${screen.tor.percent}%"
    screen.tor !is TorState.On -> "Waiting for Tor"
    else -> when (screen.connections[screen.me?.relay] ?: TransportState.DISCONNECTED) {
        TransportState.CONNECTED -> "On. You can switch to another app, but don't close this one"
        TransportState.DEGRADED -> "The Soroban missed an answer. Trying again"
        TransportState.ERROR -> "The Soroban doesn't answer. Trying again"
        TransportState.CONNECTING, TransportState.DISCONNECTED -> "Connecting to the Soroban"
    }
}

@Composable
private fun ColumnScope.MyCardPage(screen: Screen, actions: Actions) {
    val me = screen.me ?: return
    BodyText("Send this card to the people you want to test with, and add theirs. It holds nothing secret.")
    Section("Card") {
        DetailRow("Name", me.name)
        DetailRow("Payment code", me.code.chunked(4).joinToString(" "), technical = true)
        DetailRow("Soroban", me.relay?.let(::relayLabel) ?: "Not chosen yet", technical = me.relay != null)
    }
    BodyText("The Soroban on it is where you look for invitations. If you change it, share your card again: the old one only works while the old Soroban does.")
    PrimaryButton("Share my card", { actions.share(me.write()) }, icon = AppIcons.Share)
}

@Composable
private fun ColumnScope.AddPersonPage(actions: Actions) {
    BodyText("On the other phone, open My card and share it with yourself. Then paste the whole text here.")
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(text, { text = it }, "Card", technical = true, singleLine = false)
    PrimaryButton("Add", { actions.addPerson(text) }, enabled = text.isNotBlank())
}

@Composable
private fun ColumnScope.RelayPage(wallet: SessionId?, screen: Screen, actions: Actions) {
    BodyText(
        "A Soroban passes on encrypted messages. It can't read them, but it sees payment codes on invitations and when " +
            "messages arrive, and it can lose or delete them.",
    )
    if (wallet != null) {
        StatusBanner("Everyone has to change it", "This wallet's messages only arrive once everyone in it has chosen the same Soroban here. Do it only if the old one is gone.", Tone.Warning)
    } else {
        BodyText("Your Dojo's own is used if it shares one. Another one here is for your card and new wallets. Wallets you already have stay on theirs.")
    }
    if (screen.isSearching) {
        LoadingState(if (screen.tor is TorState.Starting) "Connecting to Tor, ${screen.tor.percent}%" else "Asking testnet Dojos. This can take two minutes")
    } else {
        PrimaryButton("Find testnet Sorobans", actions.findServers)
    }
    val relays = screen.servers.filter { it.relay != null }
    if (relays.isNotEmpty()) {
        Section("From Dojo Bay") {
            for (server in relays) NavigationRow(server.name, relayLabel(server.relay!!), icon = AppIcons.Network) { actions.useRelay(server.relay) }
        }
    }
    val mine = screen.me?.relay
    if (wallet != null && mine != null) SecondaryButton("Use the one on my card, ${relayLabel(mine)}", { actions.useRelay(mine) })
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(text, { text = it }, "Or paste an onion address", technical = true, singleLine = false)
    SecondaryButton("Use this Soroban", { actions.useRelay(text) }, enabled = text.isNotBlank())
}

@Composable
private fun ColumnScope.NewWalletPage(screen: Screen, actions: Actions) {
    var name by rememberSaveable { mutableStateOf("") }
    var size by rememberSaveable { mutableStateOf(1) }
    val chosen = remember { mutableStateListOf<String>() }
    val (threshold, count) = WalletTerms.SIZES[size]
    AppTextField(name, { name = it }, "Wallet name")
    Section("Approvals needed") {
        WalletTerms.SIZES.forEachIndexed { index, (needed, all) ->
            ChoiceRow("$needed of $all", "$needed of $all people approve each payment", index == size) { size = index }
        }
    }
    Section("Invite ${count - 1} ${if (count == 2) "person" else "people"}") {
        for (person in screen.people) {
            CheckRow(
                person.name, short(person.code), person.code in chosen,
                { if (it) chosen += person.code else chosen -= person.code },
                enabled = person.code in chosen || chosen.size < count - 1, paymentCode = person.code,
            )
        }
    }
    if (screen.people.size < count - 1) BodyText("You need ${count - 1} people for this size. Add more on the first page.")
    PrimaryButton(
        "Create collaborative wallet", { actions.createWallet(name, threshold, chosen.toList()) },
        enabled = WalletTerms.isNameValid(name.trim()) && chosen.size == count - 1,
    )
    BodyText("Everyone needs version 0.4 or newer of this app, but can use a Dojo of their own. The wallet's messages go through your Soroban. Everyone also has to be there at the same time: at the end you compare a code with each other.")
}

@Composable
private fun ColumnScope.SessionPage(session: CollaborationSession, screen: Screen, actions: Actions) {
    StatusBanner(session.terms.walletName, summary(session, screen), session.state.tone())
    if (session.state == AWAITING_REVIEW && screen.nameOf(session.initiator) == null) {
        StatusBanner("You don't have this person's card", "Anyone who knows your payment code can invite you. Accept only if you expected it.", Tone.Warning)
    }
    val relay = session.terms.relay
    if (screen.isListening && (session.canPay || !session.state.isOver) && screen.connections[relay] == TransportState.ERROR) {
        StatusBanner("This wallet's Soroban doesn't answer", "Its messages wait until ${relayLabel(relay!!)} is back. Your choice of Dojo doesn't change that.", Tone.Warning)
    }
    if (session.state == INVITING) for (person in session.others) {
        val inbox = screen.people.find { it.code == person.value }?.relay
        if (inbox != relay && screen.connections[inbox] == TransportState.ERROR) {
            StatusBanner("${screen.title(person, session)}'s Soroban doesn't answer", "The invitation can't be left there. Ask for a new card, add it, and invite again.", Tone.Warning)
        }
    }
    val progress = screen.wallets[session.id]
    if (session.state == IN_PROGRESS && progress is WalletProgress.CompareCode) CompareCode(session, progress, actions)
    if (session.canPay) PhonesSection(session, screen, actions)
    if (session.state == COMPLETED && progress is WalletProgress.Made) WalletSection(session, progress, screen, actions)
    Section("Terms") {
        DetailRow("Approvals", "${session.terms.threshold} of ${session.terms.participants.size}")
        DetailRow("Network", "Testnet4")
        DetailRow("Invited by", screen.title(session.initiator, session))
        if (relay != null && session.canPay) NavigationRow("Soroban", "${relayLabel(relay)} · Carries this wallet's messages") { actions.open(Page.Relay(session.id)) }
        else if (relay != null) DetailRow("Soroban", relayLabel(relay), technical = true)
        if (!session.state.isOver && !session.isCodeConfirmed) DetailRow("Ends", "At ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(session.terms.expiresAt))}")
    }
    Section("People") {
        for (person in session.terms.participants) {
            val (status, tone) = status(person, session)
            ParticipantRow(screen.title(person, session), person.value, short(person.value), status, tone)
        }
    }
    when {
        session.state == COMPLETED && progress is WalletProgress.Made -> Section("For other software") {
            DetailRow("Watch-only descriptor", progress.descriptor, technical = true)
        }
        session.state == COMPLETED && progress is WalletProgress.Unusable -> StatusBanner("This phone can't open its share", progress.reason, Tone.Error)
    }
    session.reason?.let { BodyText(screen.withNames(it, session)) }
    if (!session.state.isOver) ListeningBanner(screen, actions)
    when {
        session.state == AWAITING_REVIEW -> ButtonPair(
            { SecondaryButton("Decline", { actions.decline(session.id) }, it) },
            { PrimaryButton("Accept", { actions.accept(session.id) }, it) },
        )
        session.canCancel -> DestructiveButton("Cancel for everyone", { actions.cancel(session.id) })
        session.state.isOver && session.isReady -> DeleteWallet(session, isSaved = session.id.value in screen.saved, actions)
        session.state.isOver -> SecondaryButton("Remove from the list", { actions.delete(session.id) })
    }
}

@Composable
private fun ColumnScope.CompareCode(session: CollaborationSession, progress: WalletProgress.CompareCode, actions: Actions) {
    Section("Compare this code") {
        DetailRow("Code", progress.code, technical = true)
    }
    if (!progress.everyoneMatches) {
        BodyText("Waiting until the other phones show their code too.")
        return
    }
    BodyText(
        "Read the code to everyone in a call or in person, not only in a chat. It has to be the same on all " +
            "${session.terms.participants.size} phones. If it isn't, someone has interfered. Don't close the app before everyone has confirmed.",
    )
    ButtonPair(
        { SecondaryButton("It's different", { actions.codeIsDifferent(session.id) }, it) },
        { PrimaryButton("All the same", { actions.confirmCode(session.id, progress.code) }, it) },
    )
}

@Composable
private fun DeleteWallet(session: CollaborationSession, isSaved: Boolean, actions: Actions) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    DestructiveButton("Delete this phone's share", { isAsking = true })
    if (isAsking) {
        ConfirmationDialog(
            title = "Delete your share of ${session.terms.walletName}?",
            text = (if (isSaved) "Only your backup file and its password can bring it back, in a newly installed app." else "It can't be brought back, because you have no backup of it.") +
                " The others keep theirs, but coins in the wallet are lost once fewer than ${session.terms.threshold} people have a share or a backup.",
            confirm = "Delete",
            onConfirm = { isAsking = false; actions.delete(session.id) },
            onDismiss = { isAsking = false },
            isDestructive = true,
        )
    }
}

private fun status(person: ParticipantId, session: CollaborationSession): Pair<String, Tone> = when {
    session.canPay && person in session.newPhones -> "New phone, not accepted yet" to Tone.Warning
    session.canPay && person in session.awaiting -> "Hasn't accepted this phone" to Tone.Pending
    person == session.endedBy && session.state == DECLINED -> "Declined" to Tone.Error
    person == session.endedBy && session.state == CANCELLED -> "Cancelled" to Tone.Error
    person in session.ready -> "Wallet ready" to Tone.Success
    session.state == IN_PROGRESS -> "Making the wallet" to Tone.Info
    person in session.accepted -> "Accepted" to Tone.Info
    session.state.isOver -> "Didn't answer" to Tone.Neutral
    person == session.self -> "Your answer is needed" to Tone.Pending
    else -> "Waiting for an answer" to Tone.Pending
}

private fun summary(session: CollaborationSession, screen: Screen): String {
    val count = session.terms.participants.size
    val by = session.endedBy?.let { screen.title(it, session) }
    return when (session.state) {
        INVITING -> "Sending the invitations"
        AWAITING_REVIEW -> "${screen.title(session.initiator, session)} invites you"
        AWAITING_PARTICIPANTS -> "${session.accepted.size} of $count accepted"
        IN_PROGRESS -> when (val progress = screen.wallets[session.id]) {
            is WalletProgress.CompareCode -> if (progress.everyoneMatches) "Compare the code with everyone" else "Making the keys together"
            is WalletProgress.Finishing -> "Finishing. ${session.ready.size} of $count wallets are ready"
            is WalletProgress.Unusable -> "This phone can't open its share"
            else -> "Everyone accepted. Making the keys together"
        }
        COMPLETED -> if (session.canPay && session.newPhones.isNotEmpty()) "${session.newPhones.keys.joinToString(" and ") { screen.title(it, session) }} came back on a new phone"
        else if (screen.payments[session.id]?.isLinking == true) "Restored. The others have to accept this phone"
        else if (screen.payments[session.id]?.payments.orEmpty().any { it.stage == PaymentStage.ASKS_ME }) "A payment needs your approval"
        else if (session.isReady) "The wallet is ready on all $count phones" else "Everyone accepted. The earlier app version made no wallet"
        DECLINED -> if (by == "You") "You declined" else "$by declined"
        CANCELLED -> if (by == "You") "You cancelled it" else "$by cancelled it"
        EXPIRED -> "Time ran out"
        FAILED -> when (session.error) {
            CollaborationError.SETUP_FAILED -> "Stopped, because ${if (by == "You") "this phone" else "$by's phone"} couldn't finish. Start again with a new invitation"
            CollaborationError.DIFFERENT_CODE -> if (by == "You") "You saw a different code" else "$by saw a different code"
            CollaborationError.INCONSISTENT_KEYS -> "Stopped, because someone sent two different keys"
            CollaborationError.DIFFERENT_WALLET -> "Stopped, because the phones ended up with different wallets"
            CollaborationError.INCONSISTENT_TERMS, null -> "Stopped, because not everyone was shown the same terms"
        }
    }
}

private fun CollaborationState.tone() = when (this) {
    COMPLETED -> Tone.Success
    FAILED -> Tone.Error
    DECLINED, CANCELLED, EXPIRED -> Tone.Warning
    AWAITING_REVIEW -> Tone.Pending
    else -> Tone.Info
}

private fun Screen.nameOf(person: ParticipantId) = people.find { it.code == person.value }?.name

internal fun Screen.title(person: ParticipantId, session: CollaborationSession) =
    if (person == session.self) "You" else nameOf(person) ?: "Someone unknown"

/** The wallet library only knows people by their payment codes. */
internal fun Screen.withNames(text: String, session: CollaborationSession) =
    session.others.fold(text) { result, person -> result.replace(person.value, title(person, session)) }

private fun relayLabel(address: String) = SorobanRelay.address(address)?.let(SorobanRelay::label) ?: address

internal fun short(code: String) = "${code.take(8)}…${code.takeLast(4)}"
