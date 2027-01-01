package app.phalanx.phone

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationState.AWAITING_REVIEW
import app.phalanx.collaboration.CollaborationState.COMPLETED
import app.phalanx.collaboration.CollaborationState.INVITING
import app.phalanx.collaboration.CollaborationState.IN_PROGRESS
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ButtonPair
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.walletcreation.WalletProgress
import java.text.DateFormat
import java.util.Date

@Composable
fun ColumnScope.NewWalletPage(screen: Screen, actions: Actions) {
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
        for (person in screen.contacts) {
            CheckRow(
                person.name, screen.detail(person), person.code in chosen,
                { if (it) chosen += person.code else chosen -= person.code },
                enabled = person.code in chosen || chosen.size < count - 1, paymentCode = person.code,
            )
        }
    }
    InvitedByNameBanner(screen, chosen)
    if (screen.contacts.size < count - 1) BodyText("You need ${count - 1} people for this size. Add more on the first page.")
    PrimaryButton(
        "Create collaborative wallet", { actions.createWallet(name, threshold, chosen.toList()) },
        enabled = WalletTerms.isNameValid(name.trim()) && chosen.size == count - 1,
    )
    BodyText("Everyone needs version 0.4 or newer of this app, but can use a Dojo of their own. The wallet's messages go through your Soroban. Everyone also has to be there at the same time: at the end you compare a code with each other.")
}

/** Says what it means to invite someone without their card. */
@Composable
fun InvitedByNameBanner(screen: Screen, chosen: List<String>) {
    val unknown = screen.contacts.filter { it.code in chosen && it.relay == null }
    if (unknown.isNotEmpty()) {
        StatusBanner("Invited by PayNym alone", "It isn't known which Soroban ${unknown.joinToString(" and ") { it.name }} looks at, so the invitation is left at every one on Dojo Bay. Their operators can't read it, but they see your payment code on it, and could work out whom it is for. With a card it goes to one Soroban only.", Tone.Info)
    }
}

/** An invitation, a setup that is under way or over, and after that the wallet. [finished] is what the app shows of its coins. */
@Composable
fun ColumnScope.SessionPage(session: CollaborationSession, screen: Screen, actions: Actions, finished: @Composable ColumnScope.(WalletProgress.Made) -> Unit = {}) {
    StatusBanner(session.terms.walletName, summary(session, screen), session.state.tone())
    if (session.state == AWAITING_REVIEW && screen.contacts.none { it.code == session.initiator.value }) {
        StatusBanner("You haven't added this person", "Anyone who knows your payment code can invite you. Accept only if you expected it.", Tone.Warning)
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
    val sought = screen.sought.filter { it.first == session.id }.map { screen.title(it.second, session) }
    if (sought.isNotEmpty()) {
        StatusBanner("Looking for ${sought.joinToString(" and ")}", "The invitation is left at every Soroban on Dojo Bay until their phone answers. They need this app, open and connected. If their own Soroban isn't on Dojo Bay, it has to be version 0.8 or newer.", Tone.Info)
    }
    val progress = screen.wallets[session.id]
    if (session.state == IN_PROGRESS && progress is WalletProgress.CompareCode) CompareCode(session, progress, actions)
    if (session.canPay) PhonesSection(session, screen, actions)
    if (session.state == COMPLETED && progress is WalletProgress.Made) finished(progress)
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
            ParticipantRow(screen.title(person, session), person.value, screen.detail(person.value, session), status, tone)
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
fun ColumnScope.CompareCode(session: CollaborationSession, progress: WalletProgress.CompareCode, actions: Actions) {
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
fun DeleteWallet(session: CollaborationSession, isSaved: Boolean, actions: Actions) {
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
