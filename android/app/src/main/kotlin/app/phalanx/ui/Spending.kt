package app.phalanx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.runtime.SideEffect
import androidx.compose.material3.SliderState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BalanceHeader
import app.phalanx.designsystem.BitcoinAddress
import app.phalanx.designsystem.BitcoinAmount
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.LinkButton
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.StatusLabel
import app.phalanx.designsystem.TextEntryDialog
import app.phalanx.designsystem.TitleRow
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.UtxoRow
import app.phalanx.model.AmountFormat
import app.phalanx.model.Coin
import app.phalanx.model.DemoAction
import app.phalanx.model.DemoState
import app.phalanx.model.DemoText
import app.phalanx.model.Member
import app.phalanx.model.MemberDecision
import app.phalanx.model.PlanError
import app.phalanx.model.PlanResult
import app.phalanx.model.Proposal
import app.phalanx.model.ProposalStage
import app.phalanx.model.SampleData
import app.phalanx.model.Sats
import app.phalanx.model.SpendPlan
import app.phalanx.model.SpendPlanner
import app.phalanx.model.TxPart
import app.phalanx.model.Wallet
import app.phalanx.model.total
import kotlin.math.roundToInt

private enum class SendStep { Details, Coins, Review }

/** The slider's range. A custom rate can go beyond it. */
private const val SLOWEST = 1
private const val FASTEST = 20

private fun priority(rate: Long) = when {
    rate < 5 -> "Low"
    rate < 12 -> "Normal"
    else -> "High"
}

/** Made-up figures. A finished app gets them from the Dojo. */
private fun sampleWait(rate: Long) = when {
    rate < 5 -> "About 12 blocks"
    rate < 12 -> "About 3 blocks"
    else -> "Next block"
}

@Composable
fun SendScreen(ui: Ui, wallet: Wallet) {
    var step by rememberSaveable { mutableStateOf(SendStep.Details) }
    var recipient by rememberSaveable { mutableStateOf("") }
    var amountText by rememberSaveable { mutableStateOf("") }
    var isSendingAll by rememberSaveable { mutableStateOf(false) }
    var label by rememberSaveable { mutableStateOf("") }
    var sliderRate by rememberSaveable { mutableStateOf(8) }
    var isRateCustom by rememberSaveable { mutableStateOf(false) }
    var customRate by rememberSaveable { mutableStateOf("") }
    var chosenIds by rememberSaveable { mutableStateOf(listOf<String>()) }

    val denomination = ui.state.settings.denomination
    val unit = denomination.unit(wallet.network)
    val spendable = ui.state.spendableCoins(wallet.id)
    // A proposal made meanwhile can reserve a coin that was chosen here.
    val chosen = spendable.filter { it.id in chosenIds }
    val coins = chosen.ifEmpty { spendable }
    val amount = AmountFormat.parse(amountText, denomination)
    val feeRate = if (isRateCustom) customRate.toLongOrNull() ?: 0 else sliderRate.toLong()
    val result = SpendPlanner.plan(coins, if (isSendingAll) null else amount ?: Sats.Zero, feeRate, chosen.isNotEmpty(), wallet.script)
    val plan = (result as? PlanResult.Ready)?.plan
    val isRecipientValid = DemoText.isDemoAddress(recipient.trim())
    val goBack = { if (step == SendStep.Details) ui.back() else step = SendStep.Details }

    BackHandler(step != SendStep.Details, goBack)
    when (step) {
        SendStep.Details -> DetailScreen(
            ui, "Send",
            bottomBar = { WalletBar(ui, wallet, WalletPage.Send) },
            mainAction = { PrimaryButton(if (wallet.isPersonal) "Review and send" else "Review", { step = SendStep.Review }, enabled = plan != null && isRecipientValid) },
        ) {
            OfflineBanner(ui)
            AppTextField(
                recipient, { recipient = it }, "To", technical = true, singleLine = false,
                error = if (recipient.isBlank() || isRecipientValid) null else "The demo accepts only its sample recipient, never a real address",
            )
            if (!isRecipientValid) {
                LinkButton("Use the sample recipient", { recipient = DemoText.address("sample-recipient") })
            }
            if (!isSendingAll) {
                AppTextField(
                    amountText, { amountText = it }, "Amount", unit = unit, technical = true,
                    keyboardType = amountKeyboard(denomination),
                    error = amountError(amountText, amount, unit, result),
                )
            }
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                BodyText(if (chosen.isEmpty()) "Available in ${wallet.name}" else "In the coins you chose")
                BitcoinAmount(coins.map { it.amount }.total(), style = AppType.rowBalance)
            }
            if (spendable.isEmpty()) {
                StatusBanner("No coins to spend", "They may be held by a proposal, frozen or unconfirmed.", Tone.Warning)
            } else if (ui.state.reservations(wallet.id).isNotEmpty()) {
                StatusBanner("Some coins are held", "Open proposals already plan to spend them.", Tone.Info)
            }
            AppCard {
                ToggleRow("Send everything", "Empties the coins being used, minus the fee", isSendingAll) { isSendingAll = it }
                RowDivider()
                NavigationRow("Coins", if (chosen.isEmpty()) "Chosen for you" else "${plural(chosen.size, "coin")} chosen by you") {
                    step = SendStep.Coins
                }
            }
            TitleRow("Transaction priority", if (isRateCustom) "Use slider" else "Custom") {
                if (!isRateCustom) customRate = sliderRate.toString()
                isRateCustom = !isRateCustom
            }
            if (isRateCustom) {
                AppTextField(
                    customRate, { customRate = it.filter(Char::isDigit).take(4) }, "Fee rate", unit = "sat/vB", technical = true,
                    keyboardType = KeyboardType.Number,
                    error = if (customRate.isEmpty() || feeRate in SpendPlanner.feeRates) null else "Use a rate from 1 to 1000",
                )
            } else {
                RateSlider(sliderRate, "${priority(feeRate)}, $feeRate sat/vB") { sliderRate = it }
            }
            AppCard {
                DetailRow("Total miner fee") {
                    if (plan == null) BodyText("Enter an amount") else BitcoinAmount(plan.fee)
                }
                RowDivider()
                DetailRow("Wait (sample)", if (feeRate == 0L) "Set a rate" else sampleWait(feeRate))
            }
            AppTextField(label, { label = it.take(60) }, "Label", support = if (wallet.isPersonal) "Only you see this" else "Everyone who reviews the proposal sees this")
        }
        SendStep.Coins -> DetailScreen(
            ui, "Choose coins", onBack = goBack,
            header = {
                val total = wallet.coins.filter { it.id in chosenIds }.map { it.amount }.total()
                BalanceHeader("Total chosen", total, Sats.Zero)
            },
            mainAction = { PrimaryButton(if (chosenIds.isEmpty()) "Let the app choose" else "Use these coins", goBack) },
        ) {
            CoinPicker(ui.state, wallet, chosenIds, onChange = { chosenIds = it })
        }
        SendStep.Review -> DetailScreen(ui, if (wallet.isPersonal) "Review payment" else "Review proposal", onBack = goBack) {
            if (plan == null) {
                EmptyState(AppIcons.Coins, "These coins are no longer free", "Go back and check the amount.")
                return@DetailScreen
            }
            PlanSummary(wallet, recipient.trim(), plan)
            FeeCard(plan.fee, plan.feeRate, plan.vsize)
            if (wallet.isPersonal) {
                SendNow(ui, wallet, recipient.trim(), label, plan)
                return@DetailScreen
            }
            BodyText("Creating a proposal doesn't send anything. ${wallet.threshold.required} people have to approve it, and that includes you if you want to take part.")
            AmountsGate(ui) {
                PrimaryButton("Create proposal", {
                    val id = "proposal-${ui.state.sequence}"
                    ui.act(DemoAction.CreateProposal(wallet.id, recipient.trim(), label, plan))
                    ui.replace(Route.ProposalReview(id))
                })
            }
        }
    }
}

/** Nobody else checks a personal payment, so it takes one more yes to the exact transaction. */
@Composable
private fun SendNow(ui: Ui, wallet: Wallet, recipient: String, label: String, plan: SpendPlan) {
    var isConfirming by remember { mutableStateOf(false) }
    val display = ui.state.settings.denomination
    fun text(amount: Sats) = "${AmountFormat.format(amount, display)} ${display.unit(wallet.network)}"
    BodyText("Only you approve payments from ${wallet.name}. Once sent, a payment can't be called back.")
    AmountsGate(ui) {
        PrimaryButton("Send payment", { isConfirming = true }, enabled = ui.state.network.isOnline)
    }
    if (!ui.state.network.isOnline) BodyText("You're offline. Nothing can be sent until you reconnect.")
    if (isConfirming && !ui.state.settings.hideBalances) {
        ConfirmationDialog(
            "Send this payment?",
            "${text(plan.amount)} goes to the address ending ${recipient.takeLast(8)}. The miner fee is ${text(plan.fee)}, " +
                "so ${text(plan.leaving)} leaves ${wallet.name}. In the demo nothing is signed or sent.",
            "Send",
            onConfirm = {
                isConfirming = false
                ui.act(DemoAction.SendPayment(wallet.id, recipient, label, plan))
                // Back to the history, where the payment now waits for a block.
                ui.back()
            },
            onDismiss = { isConfirming = false },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RateSlider(rate: Int, description: String, onChange: (Int) -> Unit) = Column {
    val colors = SliderDefaults.colors(activeTrackColor = AppColors.ArcticBlue, inactiveTrackColor = AppColors.Outline)
    Text(description, style = AppType.body, color = AppColors.TextPrimary)
    val state = remember { SliderState(rate.toFloat(), trackRange = SLOWEST.toFloat()..FASTEST.toFloat()) }
    SideEffect { state.value = rate.toFloat() }
    Slider(
        state = state,
        onValueChange = { onChange(it.roundToInt()) },
        modifier = Modifier.semantics {
            contentDescription = "Transaction priority"
            stateDescription = description
        },
        thumb = { Box(Modifier.size(20.dp).background(AppColors.ArcticBlue, CircleShape)) },
        track = {
            SliderDefaults.Track(it, Modifier.height(4.dp), colors = colors, drawStopIndicator = null, thumbTrackGapSize = 0.dp)
        },
    )
}

private fun amountError(text: String, amount: Sats?, unit: String, result: PlanResult): String? {
    if (text.isEmpty()) return null
    if (amount == null) return "Enter an amount in $unit"
    return when ((result as? PlanResult.Failed)?.error) {
        PlanError.NotEnough -> "Not enough to cover this and the fee"
        PlanError.AmountTooSmall -> "Too small to send"
        PlanError.NoCoins, PlanError.FeeRateOutOfRange, null -> null
    }
}

@Composable
private fun PlanSummary(wallet: Wallet, recipient: String, plan: SpendPlan) = AppCard {
    DetailRow("From", wallet.name)
    RowDivider()
    DetailRow("Network", wallet.network.title)
    RowDivider()
    DetailRow("To") { BitcoinAddress(recipient) }
    RowDivider()
    DetailRow("They receive") { BitcoinAmount(plan.amount) }
    RowDivider()
    DetailRow("Leaves the account, fee included") { BitcoinAmount(plan.leaving) }
    RowDivider()
    DetailRow("Change, back to this account") { BitcoinAmount(plan.change) }
}

/** Nobody should agree to amounts that they can't see, so hidden balances come first. */
@Composable
private fun AmountsGate(ui: Ui, content: @Composable () -> Unit) =
    if (ui.state.settings.hideBalances) {
        PrimaryButton("Show amounts to continue", { ui.act(DemoAction.ToggleBalances) }, icon = AppIcons.Eye)
    } else {
        content()
    }

// Coins

private fun coinStatus(state: DemoState, wallet: Wallet, coin: Coin): Pair<String, Tone> {
    val holder = state.reservations(wallet.id)[coin.id]
    return when {
        holder != null -> "Held by \"${holder.label}\"" to Tone.Warning
        coin.isFrozen -> "Frozen on this phone" to Tone.Info
        !coin.isConfirmed -> "Unconfirmed" to Tone.Warning
        else -> plural(coin.confirmations, "confirmation") to Tone.Success
    }
}

private enum class CoinFilter(val title: String, val matches: (Coin) -> Boolean) {
    All("All coins", { true }),
    Confirmed("Confirmed", { it.isConfirmed }),
    Unconfirmed("Unconfirmed", { !it.isConfirmed }),
    Large("0.01 or more", { it.amount >= Sats(1_000_000) }),
}

@Composable
fun ColumnScope.WalletCoins(ui: Ui, wallet: Wallet) {
    var filter by rememberSaveable { mutableStateOf(CoinFilter.All) }
    val coins = wallet.coins.filter(filter.matches).sortedByDescending { it.amount }
    BodyText("Each payment you receive is a separate coin. Freezing one keeps this phone from choosing it.", Modifier.padding(top = 16.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        StatusLabel("Showing: ${filter.title}", Tone.Info, Modifier.weight(1f).align(Alignment.CenterVertically))
        OverflowMenu("Filter coins", CoinFilter.entries.map { it.title to { filter = it } })
    }
    AppCard {
        if (coins.isEmpty()) EmptyState(AppIcons.Coins, "No coins here", "Nothing matches this filter.")
        DividedRows(coins) { coin ->
            val (status, tone) = coinStatus(ui.state, wallet, coin)
            UtxoRow(coin.label, coin.amount, coin.address, status, tone) {
                ui.go(Route.CoinDetail(wallet.id, coin.id))
            }
        }
    }
}

@Composable
private fun CoinPicker(state: DemoState, wallet: Wallet, chosenIds: List<String>, onChange: (List<String>) -> Unit) {
    val spendable = state.spendableCoins(wallet.id).map { it.id }.toSet()
    BodyText("Every coin you choose is spent, and what's left comes back as change. Choose none to let the app decide.", Modifier.padding(top = 16.dp))
    AppCard {
        DividedRows(wallet.coins.sortedByDescending { it.amount }) { coin ->
            val (status, tone) = coinStatus(state, wallet, coin)
            UtxoRow(
                coin.label, coin.amount, coin.address, status, tone,
                isSelected = coin.id in chosenIds,
                onSelect = { onChange(if (it) chosenIds + coin.id else chosenIds - coin.id) },
                isEnabled = coin.id in spendable,
            )
        }
    }
}

@Composable
fun CoinDetailScreen(ui: Ui, wallet: Wallet, coin: Coin) = DetailScreen(
    ui, "Coin",
    header = { BalanceHeader(if (coin.isChange) "Change from an earlier payment" else "Received", coin.amount, Sats.Zero) },
) {
    var isLabelling by remember { mutableStateOf(false) }
    val origin = coin.id.substringBefore(':')
    val holder = ui.state.reservations(wallet.id)[coin.id]
    val (status, tone) = coinStatus(ui.state, wallet, coin)
    AppCard {
        DetailRow("Status") { StatusLabel(status, tone) }
        RowDivider()
        NavigationRow("Label", coin.label.ifEmpty { "Add a label" }, AppIcons.Edit) { isLabelling = true }
        RowDivider()
        DetailRow("Address") { BitcoinAddress(coin.address) }
        RowDivider()
        NavigationRow("Came from", "Open the transaction", AppIcons.Receive) { ui.go(Route.TransactionDetail(wallet.id, origin)) }
        if (holder != null) {
            RowDivider()
            NavigationRow("Held by a proposal", holder.label, AppIcons.Document) { ui.go(Route.ProposalReview(holder.id)) }
        }
        RowDivider()
        ToggleRow("Freeze on this phone", if (wallet.isPersonal) "The app won't choose it when you send" else "Other participants can still propose spending it", coin.isFrozen) {
            ui.act(DemoAction.ToggleFreeze(wallet.id, coin.id))
        }
    }
    if (isLabelling) {
        TextEntryDialog(
            "Label coin", "Label", coin.label, allowEmpty = true,
            onSave = {
                ui.act(DemoAction.LabelCoin(wallet.id, coin.id, it))
                isLabelling = false
            },
            onDismiss = { isLabelling = false },
        )
    }
}

// Proposals

private enum class ProposalQuestion { Approve, Reject, Cancel }

@Composable
fun ProposalScreen(ui: Ui, proposal: Proposal, wallet: Wallet) = DetailScreen(
    ui, "Proposal",
    header = { BalanceHeader("Leaves ${wallet.name}, fee included", -proposal.plan.leaving, Sats.Zero) },
) {
    var question by remember { mutableStateOf<ProposalQuestion?>(null) }
    val (status, tone) = proposalStatus(proposal, wallet)
    val isOnline = ui.state.network.isOnline
    val initiator = ui.state.memberName(proposal.initiatorId)

    OfflineBanner(ui)
    StatusBanner(status, stageExplanation(proposal.stage), tone)
    AppCard {
        DetailRow("What it's for", proposal.label)
        RowDivider()
        DetailRow("Started by", "$initiator, ${dateTime(proposal.createdAt)}")
        if (proposal.stage == ProposalStage.AwaitingApproval) {
            RowDivider()
            DetailRow("Expires", dateTime(proposal.expiresAt))
        }
    }
    PlanSummary(wallet, proposal.recipient, proposal.plan)
    FeeCard(proposal.plan.fee, proposal.plan.feeRate, proposal.plan.vsize)
    Section("Progress") {
        DetailRow("Approvals", "${proposal.approvals} of ${wallet.threshold.required} needed")
        RowDivider()
        DetailRow("Signatures", "${proposal.signatures} of ${wallet.threshold.required} needed")
        RowDivider()
        DividedRows(wallet.members) { member ->
            val (decision, decisionTone) = decisionStatus(proposal.decisions.getValue(member.id))
            ParticipantRow(ui.state.memberName(member.id), ui.state.paymentCode(member.id), null, decision, decisionTone)
        }
    }
    SecondaryButton("Inspect transaction", { ui.go(Route.ProposalTransaction(proposal.id)) }, icon = AppIcons.Document)
    if (proposal.needsYou) {
        AmountsGate(ui) {
            PrimaryButton("Approve and participate", { question = ProposalQuestion.Approve }, enabled = isOnline)
        }
        DestructiveButton("Reject", { question = ProposalQuestion.Reject }, enabled = isOnline)
    }
    if (proposal.initiatorId == Member.YOU && proposal.stage.isOpen) {
        DestructiveButton("Cancel proposal", { question = ProposalQuestion.Cancel })
    }
    nextStep(proposal)?.let { next ->
        DemoControls("Play the part of the other participants and the network.") {
            SecondaryButton(next, { ui.act(DemoAction.AdvanceProposal(proposal.id)) }, enabled = isOnline)
        }
    }

    question?.let { asked ->
        val dismiss = { question = null }
        when (asked) {
            ProposalQuestion.Approve -> ConfirmationDialog(
                "Approve this payment?",
                "You agree to the recipient, amount and fee shown, and your phone takes part in signing. In the demo nothing is signed.",
                "Approve", { ui.act(DemoAction.ApproveProposal(proposal.id)); dismiss() }, dismiss,
            )
            ProposalQuestion.Reject -> ConfirmationDialog(
                "Reject this payment?",
                "The others can still approve it if enough of them agree.",
                "Reject", { ui.act(DemoAction.RejectProposal(proposal.id)); dismiss() }, dismiss, isDestructive = true,
            )
            ProposalQuestion.Cancel -> ConfirmationDialog(
                "Cancel this proposal?",
                "Its coins become free to use again. Approvals so far no longer count.",
                "Cancel proposal", { ui.act(DemoAction.CancelProposal(proposal.id)); dismiss() }, dismiss, isDestructive = true,
            )
        }
    }
}

private fun stageExplanation(stage: ProposalStage) = when (stage) {
    ProposalStage.AwaitingApproval -> "Nothing is signed or sent until enough people approve."
    ProposalStage.CollectingSignatures -> "Enough people approved. Their phones are now signing."
    ProposalStage.Finalized -> "The transaction is complete, but no payment has been sent."
    ProposalStage.Broadcast -> "The payment is on its way and can't be cancelled."
    ProposalStage.Confirmed -> "The payment is in a block."
    ProposalStage.Rejected -> "Too few people are left to approve it. Nothing was sent."
    ProposalStage.Cancelled -> "The person who started it called it off. Nothing was sent."
    ProposalStage.Expired -> "Not enough people approved in time. Nothing was sent."
}

/** The demo button's label, or null when only you, or nobody, can move the proposal on. */
private fun nextStep(proposal: Proposal): String? = when (proposal.stage) {
    ProposalStage.AwaitingApproval -> "Next person approves".takeIf {
        proposal.decisions.any { it.key != Member.YOU && it.value == MemberDecision.Waiting }
    }
    ProposalStage.CollectingSignatures -> "Add the next signature"
    ProposalStage.Finalized -> "Broadcast"
    ProposalStage.Broadcast -> "Mine a block"
    else -> null
}

/** Sets the demo's own buttons apart from what a finished app would show. */
@Composable
fun DemoControls(text: String, content: @Composable () -> Unit) {
    StatusBanner("Demo controls", text, Tone.Info)
    content()
}

@Composable
fun ProposalTransactionScreen(ui: Ui, proposal: Proposal, wallet: Wallet) =
    DetailScreen(ui, "Inspect transaction") {
        val plan = proposal.plan
        BodyText("Check this against what you agreed. Your phone works these figures out itself and doesn't rely on whoever started the proposal.")
        TransactionParts("Spends ${plural(plan.inputs.size, "coin")}", plan.inputs.map { TxPart(it.address, it.amount, isOwned = true) })
        TransactionParts("To", listOf(TxPart(proposal.recipient, plan.amount, isOwned = false)))
        if (plan.change > Sats.Zero) {
            TransactionParts("Change", listOf(TxPart(SampleData.changeAddress(proposal.id, wallet.script), plan.change, isOwned = true, isChange = true)))
        }
        FeeCard(plan.fee, plan.feeRate, plan.vsize)
        AppCard { DetailRow("Signatures needed", "${wallet.threshold.required} of ${wallet.threshold.total}") }
    }
