package app.phalanx.wallet

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.designsystem.AmountsGate
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.ApprovalArrows
import app.phalanx.designsystem.ArrowApproval
import app.phalanx.designsystem.BalanceHeader
import app.phalanx.designsystem.BitcoinAddress
import app.phalanx.designsystem.BitcoinAmount
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.LocalAmountDisplay
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RateSlider
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.ShotPicture
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.TitleRow
import app.phalanx.designsystem.Tone
import app.phalanx.model.AmountFormat
import app.phalanx.model.Denomination
import app.phalanx.model.Sats
import app.phalanx.phone.Approvals
import app.phalanx.phone.ApproverChoice
import app.phalanx.phone.FeeWarning
import app.phalanx.phone.Page
import app.phalanx.phone.PaymentActions
import app.phalanx.phone.PaymentWarnings
import app.phalanx.phone.ScanIcon
import app.phalanx.phone.Screen
import app.phalanx.phone.and
import app.phalanx.phone.approval
import app.phalanx.phone.approvalCount
import app.phalanx.phone.rememberApprovers
import app.phalanx.phone.status
import app.phalanx.phone.title
import app.phalanx.phone.tone
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer
import app.phalanx.proposals.PaymentStage
import app.phalanx.proposals.SharedPayment
import app.phalanx.signer.OutputOwner
import java.util.Locale

/** The slider's least range. A custom rate can go beyond it. */
private const val FASTEST = 20

@Composable
fun SendScreen(ui: Ui, session: CollaborationSession, draft: Draft?) {
    val screen = ui.screen
    val wallet = screen.payments[session.id]
    val coins = wallet?.coins
    val bar = @Composable { WalletBar(ui, Page.Session(session.id), WalletPart.Send) }
    if (coins == null || wallet.isLinking || coins.spendable == 0L) {
        DetailScreen(ui, "Send", bottomBar = bar) {
            when {
                wallet?.isLinking == true -> EmptyState(AppIcons.Shield, "This phone can't approve payments yet", "The others have to accept it first. The wallet's page shows the code to compare.")
                coins == null -> {
                    EmptyState(AppIcons.Coins, "The coins aren't known yet", "The app looks them up through your Dojo before you can pay.")
                    if (screen.looking == session.id) LoadingState(screen.waiting("Asking the Dojo")) else SecondaryButton("Look up the coins", { ui.actions.lookUp(session.id) }, enabled = screen.looking == null)
                }
                else -> EmptyState(AppIcons.Coins, "No coins to spend", if (coins.total > 0) "They still wait for a block." else "First someone has to pay this wallet.")
            }
        }
        return
    }
    val display = LocalAmountDisplay.current
    val suggested = coins.feeRate
    val range = 1..maxOf(FASTEST, suggested.toInt() * 2)
    var to by rememberSaveable { mutableStateOf(draft?.to.orEmpty()) }
    var amountText by rememberSaveable { mutableStateOf(draft?.let { AmountFormat.format(Sats(it.sats), display.denomination) }.orEmpty()) }
    var rate by rememberSaveable { mutableStateOf((draft?.feeRate ?: suggested).toInt()) }
    var isCustom by rememberSaveable { mutableStateOf(rate !in range) }
    var customRate by rememberSaveable { mutableStateOf("$rate") }
    val chosen = rememberApprovers(session, draft)
    val amount = AmountFormat.parse(amountText, display.denomination)?.takeIf { it > Sats.Zero }
    val feeRate = if (isCustom) customRate.toLongOrNull() else rate.toLong()
    val hasEnough = amount == null || amount.value <= coins.spendable
    DetailScreen(
        ui, "Send", bottomBar = bar,
        mainAction = {
            PrimaryButton(
                "Review", { ui.actions.prepare(session.id, Draft(to.trim(), amount!!.value, feeRate!!, listOf(session.self.value) + chosen)) },
                enabled = to.isNotBlank() && amount != null && hasEnough && feeRate != null && chosen.size == session.terms.threshold - 1,
            )
        },
    ) {
        AppTextField(to, { to = it }, "To", technical = true, singleLine = false, support = "A testnet address", action = {
            ScanIcon("Scan an address", "This code isn't a testnet address", PaymentRequest::read) { request ->
                to = request.address
                // The code of a shop can name its price.
                if (request.amount != null) amountText = AmountFormat.format(request.amount, display.denomination)
            }
        })
        AppTextField(
            amountText, { amountText = it }, "Amount", unit = display.unit, technical = true,
            keyboardType = if (display.denomination == Denomination.Btc) KeyboardType.Decimal else KeyboardType.Number,
            error = if (amountText.isEmpty()) null else if (amount == null) "Enter an amount in ${display.unit}" else if (!hasEnough) "Not enough to cover this and the fee" else null,
        )
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            BodyText("Available in ${session.terms.walletName}")
            BitcoinAmount(Sats(coins.spendable), style = AppType.rowBalance)
        }
        TitleRow("Transaction priority", if (isCustom) "Use slider" else "Custom") {
            if (isCustom) rate = (customRate.toIntOrNull() ?: suggested.toInt()).coerceIn(range) else customRate = "$rate"
            isCustom = !isCustom
        }
        if (isCustom) {
            AppTextField(customRate, { customRate = it.filter(Char::isDigit).take(4) }, "Fee rate", unit = "sat/vB", technical = true, keyboardType = KeyboardType.Number)
        } else {
            val speed = if (rate < suggested) "Slower" else if (rate > suggested) "Faster" else "Suggested"
            RateSlider(rate, range, "$speed, $rate sat/vB") { rate = it }
        }
        BodyText("Your Dojo suggests $suggested sat/vB to get into a block within about an hour.")
        ApproverChoice(session, screen, chosen)
        BodyText("They need the app open at the same time as you.")
    }
}

@Composable
fun ReviewScreen(ui: Ui, session: CollaborationSession, offer: Offer) {
    val (payment, quote) = offer
    val fee = quote.feeSats.toLong()
    val others = and(payment.signers.filter { it != session.self.value }.map { ui.screen.title(ParticipantId(it), session) })
    DetailScreen(ui, "Review payment", header = { BalanceHeader("Leaves ${session.terms.walletName}, fee included", Sats(-payment.sats.toLong() - fee), Sats.Zero) }) {
        BodyText("Compare the address with the one you were given. Nobody else has seen this payment yet.", Modifier.padding(top = 16.dp))
        AppCard {
            DetailRow("To") { BitcoinAddress(payment.to) }
            RowDivider()
            DetailRow("They receive") { BitcoinAmount(Sats(payment.sats.toLong())) }
            RowDivider()
            DetailRow("Miner fee") { BitcoinAmount(Sats(fee)) }
            RowDivider()
            DetailRow("Fee rate", "${payment.feeRate} sat/vB", technical = true)
            RowDivider()
            DetailRow("Change, back to this wallet") { BitcoinAmount(Sats(quote.changeSats.toLong())) }
            RowDivider()
            DetailRow("Spends", plural(payment.coins.size, "coin"))
            RowDivider()
            DetailRow("Approved by", "You and $others")
        }
        FeeWarning(fee, payment.sats.toLong())
        AmountsGate(ui::showAmounts) { PrimaryButton("Approve and ask $others", { ui.actions.propose(session.id, offer) }) }
        BodyText("Once $others approved too, this phone sends it. You can cancel it until then.")
    }
}

@Composable
private fun ApprovalArrows(session: CollaborationSession, payment: SharedPayment, screen: Screen) {
    val signers = payment.proposal.signers.sortedByDescending { it == payment.proposal.proposer }
    val given = approvalCount(session, payment)
    val arrows = signers.map { person ->
        val (_, tone) = approval(person, session, payment)
        val status = when (tone) {
            Tone.Success -> "Approved"
            Tone.Pending -> "Not yet"
            else -> "Unknown"
        }
        ArrowApproval(screen.title(ParticipantId(person), session), tone == Tone.Success, status, tone)
    }
    ApprovalArrows(arrows, if (given == null) "${signers.size} approvals needed" else "$given of ${signers.size} approvals")
}

@Composable
fun PaymentScreen(ui: Ui, session: CollaborationSession, payment: SharedPayment) {
    val proposal = payment.proposal
    val fee = proposal.feeSats.toLong()
    val proposer = ui.screen.title(ParticipantId(proposal.proposer), session)
    DetailScreen(ui, "Payment", header = { BalanceHeader("Leaves ${session.terms.walletName}, fee included", Sats(-payment.leaving), Sats.Zero)
        when {
            payment.isOpen -> ApprovalArrows(session, payment, ui.screen)
            payment.stage == PaymentStage.SENT -> {
                val event = ui.screen.payments[session.id]?.coins?.history.orEmpty().find { it.txid == proposal.txid }
                ShotPicture(proposal.signers.size, isInBlock = event?.block != null)
            }
        }
    }) {
        StatusBanner(status(payment, session, ui.screen), if (payment.isOpen) "Nothing is sent until enough people approve." else null, payment.stage.tone())
        if (payment.stage == PaymentStage.ASKS_ME) {
            BodyText(if (payment.isMine) "You proposed it, but haven't approved it yet." else "Ask $proposer outside this app what it is for, and compare the address.")
        }
        Section("To") {
            DividedRows(proposal.outputs) { output ->
                val owner = when (val owner = output.owner) {
                    OutputOwner.SomeoneElse -> "Someone else"
                    is OutputOwner.ThisWallet -> "This wallet's address ${owner.index}"
                    is OutputOwner.Change -> "Change, back to this wallet"
                }
                Column {
                    DetailRow(owner) { output.address?.let { BitcoinAddress(it) } ?: BodyText("A script without an address: ${output.script}") }
                    DetailRow("Amount") { BitcoinAmount(Sats(output.sats.toLong())) }
                }
            }
        }
        Section("Miner fee") {
            DetailRow("Fee") { BitcoinAmount(Sats(fee)) }
            RowDivider()
            DetailRow("Rate", "${"%.1f".format(Locale.ROOT, proposal.feeRate)} sat/vB", technical = true)
            RowDivider()
            DetailRow("Spends", plural(proposal.coins.size, "coin"))
            RowDivider()
            DetailRow("Transaction ID", proposal.txid, technical = true)
        }
        FeeWarning(fee, payment.paid)
        PaymentWarnings(payment)
        Approvals(session, payment, ui.screen)
        PaymentActions(session, payment, ui.screen, ui.actions, approve = { AmountsGate(ui::showAmounts, it) })
    }
}
