package app.phalanx.messagingtest

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.model.AmountFormat
import app.phalanx.model.Denomination
import app.phalanx.model.Sats
import app.phalanx.phone.Actions
import app.phalanx.phone.Approvals
import app.phalanx.phone.ApproverChoice
import app.phalanx.phone.FeeWarning
import app.phalanx.phone.Page
import app.phalanx.phone.PaymentActions
import app.phalanx.phone.PaymentWarnings
import app.phalanx.phone.Screen
import app.phalanx.phone.and
import app.phalanx.phone.groups
import app.phalanx.phone.rememberApprovers
import app.phalanx.phone.status
import app.phalanx.phone.title
import app.phalanx.phone.tone
import app.phalanx.phone.withNames
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.SharedPayment
import app.phalanx.walletcreation.WalletProgress

private const val UNIT = "tsats"

private fun amount(sats: Long) = "${AmountFormat.format(Sats(sats), Denomination.Sats)} $UNIT"

/** What a finished wallet has, and what can be done with it. */
@Composable
internal fun ColumnScope.WalletSection(session: CollaborationSession, made: WalletProgress.Made, screen: Screen, actions: Actions) {
    val wallet = screen.payments[session.id]
    val coins = wallet?.coins
    wallet?.problem?.let { StatusBanner("Something to know", screen.withNames(it, session), Tone.Warning) }
    Section("Coins") {
        when {
            screen.dojo == null -> NavigationRow("Choose a Dojo", "To see the wallet's coins and pay with them", icon = AppIcons.Coins) { actions.open(Page.Dojo) }
            coins == null -> DetailRow("Balance", "Not looked up yet")
            else -> {
                DetailRow("Balance", amount(coins.total))
                if (coins.spendable < coins.total) DetailRow("Waiting for a block", amount(coins.total - coins.spendable))
            }
        }
        val address = coins?.receiveAddress ?: made.address
        DetailRow(if (coins == null || address == made.address) "First receive address" else "Next receive address", groups(address), technical = true)
    }
    if (coins?.missesPast == true) {
        StatusBanner(
            "This balance may be too low", "The wallet was paid before at addresses where this Dojo knows of nothing. Try another Dojo before you rely on it.",
            Tone.Warning, action = "Choose a Dojo", onAction = { actions.open(Page.Dojo) },
        )
    } else if (coins?.isUnused == true) {
        BodyText("This Dojo knows of no payment to this wallet. If you expected coins, another Dojo may find them.")
    }
    if (screen.looking == session.id) {
        LoadingState(screen.waiting("Asking the Dojo"))
    } else if (screen.dojo != null) {
        SecondaryButton("Look up the coins", { actions.lookUp(session.id) }, enabled = screen.looking == null)
    }
    SecondaryButton("Share the address", { actions.share(coins?.receiveAddress ?: made.address) }, icon = AppIcons.Share)
    BodyText("Only send Testnet4 coins here. They are lost if fewer than ${session.terms.threshold} people keep their phone or a backup.")
    val payments = wallet?.payments.orEmpty()
    if (payments.isNotEmpty()) {
        Section("Payments") {
            for (payment in payments) {
                NavigationRow(amount(payment.paid), status(payment, session, screen), icon = AppIcons.Outgoing) {
                    actions.open(Page.Payment(session.id, payment.proposal.id))
                }
            }
        }
    }
    if (coins != null && coins.spendable > 0 && !wallet.isLinking) PrimaryButton("New payment", { actions.open(Page.NewPayment(session.id)) }, icon = AppIcons.Send)
}

@Composable
internal fun ColumnScope.NewPaymentPage(session: CollaborationSession, draft: Draft?, screen: Screen, actions: Actions) {
    val coins = screen.payments[session.id]?.coins ?: return
    var to by rememberSaveable { mutableStateOf(draft?.to.orEmpty()) }
    var sats by rememberSaveable { mutableStateOf(draft?.sats?.toString().orEmpty()) }
    var fee by rememberSaveable { mutableStateOf("${draft?.feeRate ?: coins.feeRate}") }
    val chosen = rememberApprovers(session, draft)
    BodyText("You can spend ${amount(coins.spendable)}, less the fee.")
    AppTextField(to, { to = it }, "Testnet address to pay", technical = true, singleLine = false)
    AppTextField(sats, { sats = it }, "Amount", unit = UNIT, keyboardType = KeyboardType.Number)
    AppTextField(
        fee, { fee = it }, "Fee rate", unit = "sats per vByte", keyboardType = KeyboardType.Number,
        support = "The Dojo suggests ${coins.feeRate} to get into a block within about an hour.",
    )
    ApproverChoice(session, screen, chosen)
    BodyText("They need version 0.3 or newer of this app, and to have it open at the same time as you.")
    val value = AmountFormat.parse(sats, Denomination.Sats)?.value
    val rate = fee.trim().toLongOrNull()
    PrimaryButton(
        "Check the payment",
        { actions.prepare(session.id, Draft(to, value!!, rate!!, listOf(session.self.value) + chosen)) },
        enabled = to.isNotBlank() && value != null && rate != null && chosen.size == session.terms.threshold - 1,
    )
}

@Composable
internal fun ColumnScope.ReviewPage(session: CollaborationSession, offer: Offer, screen: Screen, actions: Actions) {
    val (payment, quote) = offer
    BodyText("Compare the address with the one you were given. Nobody else has seen this payment yet.")
    Section("Payment") {
        DetailRow("Pays", amount(payment.sats.toLong()))
        DetailRow("To", groups(payment.to), technical = true)
        DetailRow("Fee", "${amount(quote.feeSats.toLong())}, ${payment.feeRate} per vByte")
        DetailRow("Back to the wallet", if (quote.changeSats == 0uL) "Nothing" else amount(quote.changeSats.toLong()))
        DetailRow("Coins used", "${payment.coins.size}")
        DetailRow("Approved by", payment.signers.joinToString { screen.title(ParticipantId(it), session) })
    }
    FeeWarning(quote.feeSats.toLong(), payment.sats.toLong())
    val others = payment.signers.filter { it != session.self.value }.joinToString(" and ") { screen.title(ParticipantId(it), session) }
    PrimaryButton("Approve and ask $others", { actions.propose(session.id, offer) })
    BodyText("Once $others approved too, this phone sends it. You can cancel it until then.")
}

@Composable
internal fun ColumnScope.PaymentPage(session: CollaborationSession, payment: SharedPayment, screen: Screen, actions: Actions) {
    val proposal = payment.proposal
    StatusBanner(amount(payment.paid), status(payment, session, screen), payment.stage.tone())
    if (payment.stage == PaymentStage.ASKS_ME) BodyText("Ask ${screen.title(ParticipantId(proposal.proposer), session)} outside this app what it is for, and compare the address.".takeIf { !payment.isMine } ?: "You proposed it, but haven't approved it yet.")
    Section("What it does") {
        for (output in proposal.outputs) DetailRow("${output.title()} ${amount(output.sats.toLong())}", output.address?.let(::groups) ?: "To a script without an address: ${output.script}", technical = true)
        DetailRow("Fee", "${amount(proposal.feeSats.toLong())}, ${"%.1f".format(java.util.Locale.ROOT, proposal.feeRate)} per vByte")
        DetailRow("Coins used", "${proposal.coins.size}")
        DetailRow("Transaction ID", proposal.txid, technical = true)
    }
    FeeWarning(proposal.feeSats.toLong(), payment.paid)
    PaymentWarnings(payment)
    Approvals(session, payment, screen)
    PaymentActions(session, payment, screen, actions)
}
