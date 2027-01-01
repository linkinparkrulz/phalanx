package app.phalanx.phone

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.runtime.toMutableStateList
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ButtonPair
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.proposals.Draft
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.SharedPayment

/** Who approves a payment besides me. Without a choice to make, everyone is asked. */
@Composable
fun rememberApprovers(session: CollaborationSession, draft: Draft?): SnapshotStateList<String> = remember {
    val others = session.others.filterNot(session::isApart).map { it.value }.takeIf { it.size == session.terms.threshold - 1 }
    (draft?.signers?.minus(session.self.value) ?: others.orEmpty()).toMutableStateList()
}

@Composable
fun ApproverChoice(session: CollaborationSession, screen: Screen, chosen: SnapshotStateList<String>) {
    val needed = session.terms.threshold - 1
    Section("Who approves it with you? Choose $needed") {
        for (person in session.others) {
            CheckRow(
                screen.title(person, session), if (session.isApart(person)) "One of you has a new phone that isn't accepted yet" else short(person.value), person.value in chosen,
                { if (it) chosen += person.value else chosen -= person.value },
                enabled = person.value in chosen || chosen.size < needed && !session.isApart(person), paymentCode = person.value,
            )
        }
    }
}

@Composable
fun FeeWarning(fee: Long, paid: Long) {
    if (fee > paid / 10) StatusBanner("The fee is high", "It is more than a tenth of the amount.", Tone.Warning)
}

/** What nobody should approve without a second look. */
@Composable
fun PaymentWarnings(payment: SharedPayment) {
    val proposal = payment.proposal
    if (proposal.outputs.any { it.address == null }) {
        StatusBanner("It pays to something unusual", "One part of it has no address, so you can't compare it.", Tone.Error)
    }
    if (payment.isChangeFar) {
        StatusBanner(
            "The rest goes to a far address",
            "It belongs to your wallet, but its number is much higher than any used so far, so wallets may not find it again. This app never does that. Refuse it.",
            Tone.Error,
        )
    }
}

@Composable
fun Approvals(session: CollaborationSession, payment: SharedPayment, screen: Screen) {
    val proposal = payment.proposal
    Section("Approvals") {
        ParticipantRow(
            screen.title(ParticipantId(proposal.proposer), session), proposal.proposer, "Proposed it",
            approval(proposal.proposer, session, payment).first, approval(proposal.proposer, session, payment).second,
        )
        for (person in proposal.signers.filter { it != proposal.proposer }) {
            val (text, tone) = approval(person, session, payment)
            ParticipantRow(screen.title(ParticipantId(person), session), person, short(person), text, tone)
        }
    }
}

/** What can be done with a payment now. [approve] can ask for something before it shows that button. */
@Composable
fun PaymentActions(session: CollaborationSession, payment: SharedPayment, screen: Screen, actions: Actions, approve: @Composable (button: @Composable () -> Unit) -> Unit = { it() }) {
    val proposal = payment.proposal
    val id = proposal.id
    if (payment.stage in setOf(PaymentStage.ASKS_ME, PaymentStage.WAITING)) ListeningBanner(screen, actions)
    when (payment.stage) {
        PaymentStage.ASKS_ME -> ButtonPair(
            { SecondaryButton("Refuse", { actions.refuse(session.id, id) }, it) },
            { approve { PrimaryButton("Approve", { actions.approve(session.id, id) }, it) } },
        )
        PaymentStage.WAITING -> if (payment.isMine) DestructiveButton("Cancel the payment", { actions.withdraw(session.id, id) }) else {
            BodyText("${screen.title(ParticipantId(proposal.proposer), session)}'s phone sends it once everyone has approved. Your approval can't be taken back.")
            Remove(session, id, actions)
        }
        PaymentStage.SIGNED -> {
            when {
                id in screen.sending -> LoadingState("Sending it through the Dojo")
                screen.dojo == null -> PrimaryButton("Choose a Dojo to send it", { actions.open(Page.Dojo) })
                else -> PrimaryButton("Send it now", { actions.send(session.id, id) }, icon = AppIcons.Send)
            }
            SecondaryButton("Share the signed transaction", { actions.share(proposal.signedTx.orEmpty()) }, icon = AppIcons.Share)
            BodyText("Everyone approved it, so whoever has the signed transaction can send it. Sending it twice is harmless.")
            if (id !in screen.sending) Remove(session, id, actions)
        }
        PaymentStage.SENT -> {
            SecondaryButton("Share the transaction ID", { actions.share(proposal.txid) }, icon = AppIcons.Share)
            Remove(session, id, actions)
        }
        PaymentStage.REFUSED -> if (payment.isMine) DestructiveButton("Cancel the payment", { actions.withdraw(session.id, id) }) else Remove(session, id, actions)
        PaymentStage.WITHDRAWN -> Remove(session, id, actions)
    }
}

@Composable
private fun Remove(session: CollaborationSession, id: String, actions: Actions) =
    SecondaryButton("Remove from the list", { actions.forget(session.id, id) })
