package app.phalanx.phone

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
import app.phalanx.collaboration.TransportState
import app.phalanx.designsystem.Tone
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.TorState
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.SharedPayment
import app.phalanx.signer.Answer
import app.phalanx.signer.Output
import app.phalanx.signer.OutputOwner
import app.phalanx.walletcreation.WalletProgress
import java.text.DateFormat
import java.util.Date

fun status(person: ParticipantId, session: CollaborationSession): Pair<String, Tone> = when {
    session.canPay && person in session.newPhones -> "New phone, not accepted yet" to Tone.Warning
    session.canPay && person in session.awaiting -> "Hasn't accepted this phone" to Tone.Pending
    person == session.endedBy && session.state == DECLINED -> "Declined" to Tone.Error
    person == session.endedBy && session.state == CANCELLED -> "Cancelled" to Tone.Error
    person in session.ready -> "Wallet ready" to Tone.Success
    session.state == IN_PROGRESS -> "Making the wallet" to Tone.Info
    person in session.accepted -> "Accepted" to Tone.Info
    session.state.isOver -> "Didn't answer" to Tone.Neutral
    person == session.self -> "Your answer is needed" to Tone.Pending
    person in session.unreached -> "Not reached yet" to Tone.Pending
    session.initiator == session.self -> "Has the invitation" to Tone.Pending
    else -> "Waiting for an answer" to Tone.Pending
}

fun summary(session: CollaborationSession, screen: Screen): String {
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

fun CollaborationState.tone() = when (this) {
    COMPLETED -> Tone.Success
    FAILED -> Tone.Error
    DECLINED, CANCELLED, EXPIRED -> Tone.Warning
    AWAITING_REVIEW -> Tone.Pending
    else -> Tone.Info
}

/** What I know them by, or else their claimed PayNym. */
fun Screen.nameOf(person: ParticipantId) = contacts.find { it.code == person.value }?.name ?: payNyms[person.value]?.name

fun Screen.detail(person: Card) = listOfNotNull(payNyms[person.code]?.name.takeIf { it != person.name }, short(person.code)).joinToString(" · ")

/** The PayNym only if it isn't already the title. */
fun Screen.detail(code: String, session: CollaborationSession) =
    listOfNotNull(payNyms[code]?.name.takeIf { it != title(ParticipantId(code), session) }, short(code)).joinToString(" · ")

fun Screen.title(person: ParticipantId, session: CollaborationSession) =
    if (person == session.self) "You" else nameOf(person) ?: "Someone unknown"

/** The wallet library only knows people by their payment codes. */
fun Screen.withNames(text: String, session: CollaborationSession) =
    session.others.fold(text) { result, person -> result.replace(person.value, title(person, session)) }

fun relayLabel(address: String) = SorobanRelay.address(address)?.let(SorobanRelay::label) ?: address

fun short(code: String) = "${code.take(8)}…${code.takeLast(4)}"

fun listeningText(screen: Screen) = when {
    !screen.isListening -> "Off. Invitations and payments don't arrive until you turn it on"
    screen.listeningProblem != null -> "${screen.listeningProblem} Trying again"
    screen.tor !is TorState.On -> screen.waiting("Waiting for Tor")
    else -> when (screen.connections[screen.me?.relay] ?: TransportState.DISCONNECTED) {
        TransportState.CONNECTED -> "On. You can switch to another app, but don't close this one"
        TransportState.DEGRADED -> "The Soroban missed an answer. Trying again"
        TransportState.ERROR -> "The Soroban doesn't answer. Trying again"
        TransportState.CONNECTING, TransportState.DISCONNECTED -> "Connecting to the Soroban"
    }
}

fun askingText(screen: Screen) = screen.waiting("Asking the PayNym directory through Tor")

fun groups(address: String) = address.chunked(4).joinToString(" ")

fun Output.title() = when (val owner = owner) {
    OutputOwner.SomeoneElse -> "Pays"
    is OutputOwner.ThisWallet -> "To this wallet's address ${owner.index}:"
    is OutputOwner.Change -> "Back to this wallet:"
}

fun approval(person: String, session: CollaborationSession, payment: SharedPayment): Pair<String, Tone> {
    val proposal = payment.proposal
    val isDone = payment.stage == PaymentStage.SENT || payment.stage == PaymentStage.SIGNED
    return when {
        person !in proposal.signers -> "Not needed" to Tone.Neutral
        isDone || person in proposal.approvedBy -> "Approved" to Tone.Success
        person in proposal.refusedBy -> "Refused" to Tone.Error
        person == session.self.value -> when (proposal.myAnswer) {
            Answer.APPROVED -> "Approved" to Tone.Success
            Answer.REFUSED -> "Refused" to Tone.Error
            Answer.WITHDRAWN -> "Not needed any more" to Tone.Neutral
            Answer.NOT_YET, Answer.NOT_ASKED -> "Your answer is needed" to Tone.Pending
        }
        // Approvals only go to the proposer.
        payment.isMine -> "Waiting for an answer" to Tone.Pending
        else -> "Only the proposer's phone knows" to Tone.Neutral
    }
}

/** How many people have approved. Null when this phone can't know, because only the proposer's phone hears of everyone. */
fun approvalCount(session: CollaborationSession, payment: SharedPayment): Int? {
    val tones = payment.proposal.signers.map { approval(it, session, payment).second }
    return if (Tone.Neutral in tones) null else tones.count { it == Tone.Success }
}

fun status(payment: SharedPayment, session: CollaborationSession, screen: Screen): String {
    val proposal = payment.proposal
    val proposer = screen.title(ParticipantId(proposal.proposer), session)
    return when (payment.stage) {
        PaymentStage.ASKS_ME -> if (payment.isMine) "Waiting for your approval" else "$proposer asks for your approval"
        PaymentStage.WAITING -> if (!payment.isMine) "You approved it" else {
            val missing = proposal.signers.filter { it != session.self.value && it !in proposal.approvedBy }
            "Waiting for ${missing.joinToString(" and ") { screen.title(ParticipantId(it), session) }}"
        }
        PaymentStage.SIGNED -> if (proposal.id in screen.sending) "Everyone approved. Sending" else "Everyone approved, but it isn't sent yet"
        PaymentStage.SENT -> if (payment.isMine) "Sent to the network" else "${payment.sentBy?.let { screen.title(it, session) }} says it was sent"
        PaymentStage.REFUSED -> if (proposal.myAnswer == Answer.REFUSED) "You refused it" else "${proposal.refusedBy.joinToString(" and ") { screen.title(ParticipantId(it), session) }} refused it"
        PaymentStage.WITHDRAWN -> "$proposer cancelled it"
    }
}

fun PaymentStage.tone() = when (this) {
    PaymentStage.ASKS_ME -> Tone.Pending
    PaymentStage.WAITING -> Tone.Info
    PaymentStage.SIGNED, PaymentStage.WITHDRAWN -> Tone.Warning
    PaymentStage.SENT -> Tone.Success
    PaymentStage.REFUSED -> Tone.Error
}

fun date(time: Long) = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(time))

fun names(sessions: List<CollaborationSession>) = and(sessions.map { it.terms.walletName })

fun and(all: List<String>) = if (all.size < 2) all.joinToString() else all.dropLast(1).joinToString() + " and " + all.last()

fun backupText(screen: Screen) = when {
    screen.unsaved.isNotEmpty() -> if (screen.savedAt == null) "None yet" else "A new one is needed"
    screen.savedAt != null -> "Made ${screen.savedAt?.let(::date)}"
    else -> "Needed once you have a wallet"
}
