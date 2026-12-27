package app.phalanx.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.phalanx.Route
import app.phalanx.WalletTab
import app.phalanx.designsystem.AppBottomBar
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTabs
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BalanceHeader
import app.phalanx.designsystem.BarItem
import app.phalanx.designsystem.BitcoinAddress
import app.phalanx.designsystem.BitcoinAmount
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ButtonPair
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.LinkButton
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PepehashGroup
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.ProposalCard
import app.phalanx.designsystem.QrCodeView
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.StatusLabel
import app.phalanx.designsystem.TabItem
import app.phalanx.designsystem.TextEntryDialog
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.TransactionRow
import app.phalanx.designsystem.WalletCard
import app.phalanx.model.AmountFormat
import app.phalanx.model.BACKUP_REMINDER_MILLIS
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.DemoAction
import app.phalanx.model.Denomination
import app.phalanx.model.MemberState
import app.phalanx.model.Sats
import app.phalanx.model.Scenario
import app.phalanx.model.Transaction
import app.phalanx.model.TxPart
import app.phalanx.model.Wallet
import app.phalanx.model.WalletStage
import app.phalanx.model.total

@Composable
fun WalletsScreen(ui: Ui) {
    var isOrdering by rememberSaveable { mutableStateOf(false) }
    val wallets = ui.state.visibleWallets
    val total = if (ui.state.network.bitcoin == BitcoinNetwork.Testnet) "Total test coins, worth nothing" else "Total balance"
    TopScreen(
        ui, "Wallets", isTitleShown = false,
        header = if (wallets.isEmpty()) null else ({
            BalanceHeader(total, wallets.map { it.confirmed }.total(), wallets.map { it.pending }.total())
        }),
        mainAction = {
            if (isOrdering) PrimaryButton("Done", { isOrdering = false })
            else PrimaryButton("Create wallet", { ui.go(Route.CreateWallet) }, icon = AppIcons.Add)
        },
    ) {
        when {
            wallets.isEmpty() -> EmptyState(
                AppIcons.Wallet, "No wallets yet", "Create one with people you trust, or join one they started.",
            )
            isOrdering -> AppCard {
                DividedRows(wallets) { wallet ->
                    OrderRow(wallet, wallets.indexOf(wallet), wallets.lastIndex) {
                        ui.act(DemoAction.MoveWallet(wallet.id, it))
                    }
                }
            }
            else -> AppCard {
                DividedRows(wallets) { wallet ->
                    val (status, tone) = walletStatus(ui.state, wallet)
                    WalletCard(
                        wallet.name, wallet.confirmed, wallet.pending, wallet.threshold,
                        wallet.members.map { ui.state.paymentCode(it.id) }, status, tone,
                        onClick = {
                            val isUsable = wallet.stage == WalletStage.Ready
                            ui.go(if (isUsable) Route.WalletDetail(wallet.id) else Route.WalletSetup(wallet.id))
                        },
                    )
                }
            }
        }
        if (!isOrdering) {
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                LinkButton("Join a wallet", { ui.go(Route.JoinWallet) })
                if (wallets.size > 1) LinkButton("Reorder wallets", { isOrdering = true })
                if (wallets.isEmpty()) {
                    LinkButton("Load the sample wallets", { ui.act(DemoAction.LoadScenario(Scenario.Standard)) })
                }
            }
        }
    }
}

@Composable
private fun OrderRow(wallet: Wallet, index: Int, last: Int, onMove: (Int) -> Unit) = Row {
    Box(Modifier.weight(1f)) { DetailRow(wallet.name, wallet.threshold.label) }
    if (index > 0) IconAction(AppIcons.Send, "Move ${wallet.name} up", { onMove(-1) })
    if (index < last) IconAction(AppIcons.Receive, "Move ${wallet.name} down", { onMove(1) })
}

enum class WalletPage { Receive, History, Send }

/** Moves between a wallet's three pages. History stays underneath, so Back always returns to it. */
@Composable
fun WalletBar(ui: Ui, wallet: Wallet, page: WalletPage) {
    fun open(route: Route) = if (page == WalletPage.History) ui.go(route) else ui.replace(route)
    AppBottomBar(
        listOf(
            BarItem("Receive", AppIcons.Receive) { if (page != WalletPage.Receive) open(Route.Receive(wallet.id)) },
            BarItem("History", AppIcons.List) { if (page != WalletPage.History) ui.back() },
            BarItem("Send", AppIcons.Send) { if (page != WalletPage.Send) open(Route.Send(wallet.id)) },
        ),
        page.ordinal,
    )
}

@Composable
fun WalletDetailScreen(ui: Ui, wallet: Wallet, initialTab: WalletTab) {
    var tab by rememberSaveable { mutableStateOf(initialTab) }
    DetailScreen(
        ui, wallet.name,
        header = {
            BalanceHeader(
                "${wallet.threshold.required} of ${wallet.threshold.total} people must approve", wallet.confirmed, wallet.pending,
            )
            PepehashGroup(wallet.members.map { ui.state.paymentCode(it.id) }, 40.dp, Modifier.padding(bottom = 12.dp))
            AppTabs(WalletTab.entries.map { TabItem(it.title) { tab = it } }, tab.ordinal)
        },
        bottomBar = { WalletBar(ui, wallet, WalletPage.History) },
    ) {
        OfflineBanner(ui)
        when (tab) {
            WalletTab.History -> WalletHistory(ui, wallet)
            WalletTab.Coins -> WalletCoins(ui, wallet)
            WalletTab.Manage -> AppCard {
                NavigationRow("Participants", memberSummary(wallet), AppIcons.People) { ui.go(Route.WalletMembers(wallet.id)) }
                RowDivider()
                NavigationRow("Backup", backupSummary(wallet, ui.now), AppIcons.Shield) { ui.go(Route.WalletBackup(wallet.id)) }
                RowDivider()
                NavigationRow("Wallet details", "Name, public details and network", AppIcons.Document) { ui.go(Route.WalletInfo(wallet.id)) }
            }
        }
    }
}

/** What still needs something to happen comes first, then finished payments by day. */
@Composable
private fun WalletHistory(ui: Ui, wallet: Wallet) = Column {
    val open = ui.state.proposalsFor(wallet.id).filter { it.stage.isOpen }
    val (confirmed, pending) = wallet.transactions.partition { it.isConfirmed }
    if (open.isNotEmpty()) {
        Section("Open proposals", color = AppColors.Warning) {
            DividedRows(open) { proposal ->
                val (status, tone) = proposalStatus(proposal, wallet)
                ProposalCard(
                    proposal.label, ui.state.memberName(proposal.initiatorId), ui.state.paymentCode(proposal.initiatorId),
                    proposal.plan.leaving, status, tone,
                ) { ui.go(Route.ProposalReview(proposal.id)) }
            }
        }
    }
    if (pending.isNotEmpty()) {
        Section("Pending", color = AppColors.Warning) { DividedRows(pending) { HistoryRow(ui, wallet, it) } }
    }
    confirmed.groupBy { date(it.timestamp) }.forEach { (day, transactions) ->
        Section(day, color = AppColors.TextSecondary) { DividedRows(transactions) { HistoryRow(ui, wallet, it) } }
    }
    if (wallet.transactions.isEmpty()) {
        EmptyState(AppIcons.Clock, "No transactions yet", "Payments to and from this wallet appear here.")
    }
}

@Composable
private fun HistoryRow(ui: Ui, wallet: Wallet, transaction: Transaction) {
    val (status, tone) = transactionStatus(transaction)
    TransactionRow(transaction.label, transaction.net, time(transaction.timestamp), status, tone) {
        ui.go(Route.TransactionDetail(wallet.id, transaction.id))
    }
}

private fun memberSummary(wallet: Wallet): String {
    val offline = wallet.members.count { it.state == MemberState.Offline }
    return "${wallet.members.size} people" + if (offline > 0) ", $offline offline" else ""
}

private fun backupSummary(wallet: Wallet, now: Long): String {
    val verifiedAt = wallet.backupVerifiedAt ?: return "Not verified"
    val suffix = if (now - verifiedAt > BACKUP_REMINDER_MILLIS) ", time to check it again" else ""
    return "Checked ${ago(verifiedAt, now)}$suffix"
}

@Composable
fun WalletMembersScreen(ui: Ui, wallet: Wallet) = DetailScreen(ui, "Participants") {
    val threshold = wallet.threshold
    BodyText("Any ${threshold.required} of these ${threshold.total} people can approve a payment from ${wallet.name}.")
    AppCard {
        DividedRows(wallet.members) { member ->
            val (status, tone) = memberStatus(member.state)
            ParticipantRow(
                ui.state.memberName(member.id), ui.state.paymentCode(member.id),
                if (member.isYou) "This phone" else null, status, tone,
                onClick = if (member.isYou) null else ({ ui.go(Route.ContactDetail(member.id)) }),
            )
        }
    }
    StatusBanner(
        "Losing people can lock the wallet",
        "If fewer than ${threshold.required} shares or backups survive, nobody can recover the Bitcoin. " +
            "Members can't be replaced yet.",
        Tone.Info,
    )
}

@Composable
fun WalletInfoScreen(ui: Ui, wallet: Wallet) = DetailScreen(ui, "Wallet details") {
    var isRenaming by remember { mutableStateOf(false) }
    AppCard {
        NavigationRow("Name on this phone", wallet.name, AppIcons.Edit) { isRenaming = true }
        RowDivider()
        DetailRow("Approval", "${wallet.threshold.label}, set when the wallet was created")
        RowDivider()
        DetailRow("Network", "${wallet.network.title}, set when the wallet was created")
        RowDivider()
        DetailRow("Address type", "Taproot (P2TR)")
        RowDivider()
        DetailRow("Fingerprint", wallet.fingerprint, technical = true)
        RowDivider()
        DetailRow("Created", dateTime(wallet.createdAt))
        RowDivider()
        DetailRow("Dojo", ui.state.network.backend.title)
    }
    BodyText("The fingerprint is a sample. In a finished wallet, everyone compares it to confirm that they share the same setup.")
    if (isRenaming) {
        TextEntryDialog(
            "Rename wallet", "Name on this phone", wallet.name,
            onSave = {
                ui.act(DemoAction.RenameWallet(wallet.id, it))
                isRenaming = false
            },
            onDismiss = { isRenaming = false },
        )
    }
}

@Composable
fun WalletBackupScreen(ui: Ui, wallet: Wallet) = DetailScreen(ui, "Wallet backup") {
    var hasFile by rememberSaveable { mutableStateOf(false) }
    var hasPassphrase by rememberSaveable { mutableStateOf(false) }
    val isUsable = wallet.stage == WalletStage.Ready || wallet.stage == WalletStage.NeedsBackup
    BodyText("This backup holds your share of ${wallet.name}. Your identity words can't restore it.")
    AppCard {
        DetailRow("Status", backupSummary(wallet, ui.now))
        RowDivider()
        DetailRow("To recover the wallet", "${wallet.threshold.required} of ${wallet.threshold.total} members need their share or its backup")
    }
    if (isUsable) {
        AppCard {
            CheckRow("I saved the backup file off this phone", "The demo doesn't create a file", hasFile, { hasFile = it })
            RowDivider()
            CheckRow("I can open it with my passphrase", "A finished app tests this for you", hasPassphrase, { hasPassphrase = it })
        }
        PrimaryButton("Mark backup as checked", {
            ui.act(DemoAction.VerifyBackup(wallet.id))
            ui.back()
        }, enabled = hasFile && hasPassphrase)
    } else {
        StatusBanner("Finish setup first", "There's no share to back up until everyone has joined.", Tone.Info)
    }
}

@Composable
fun ReceiveScreen(ui: Ui, wallet: Wallet) = DetailScreen(
    ui, wallet.name, bottomBar = { WalletBar(ui, wallet, WalletPage.Receive) },
) {
    if (!wallet.canReceive) {
        EmptyState(AppIcons.Shield, "Not ready to receive", "Finish setup and check your backup first.")
        PrimaryButton("Open setup", { ui.go(Route.WalletSetup(wallet.id)) })
        return@DetailScreen
    }
    val context = LocalContext.current
    var isAdvanced by rememberSaveable { mutableStateOf(false) }
    var isVerified by rememberSaveable(wallet.receiveIndex) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        QrCodeView(wallet.receiveAddress)
        BitcoinAddress(wallet.receiveAddress, textAlign = TextAlign.Center)
        StatusLabel("Sample address. Nothing can be sent to it.", Tone.Warning)
    }
    ButtonPair(
        { SecondaryButton("Copy", { copyText(context, "Sample address", wallet.receiveAddress) }, it, icon = AppIcons.Copy) },
        {
            SecondaryButton("Share", {
                shareText(context, "Sample address from a demo app. It can't receive Bitcoin: ${wallet.receiveAddress}")
            }, it, icon = AppIcons.Share)
        },
    )
    AppCard {
        CheckRow(
            "I compared this address",
            "Another participant sees the same address ${wallet.receiveIndex} on ${wallet.network.title}",
            isVerified, { isVerified = it },
        )
        RowDivider()
        NavigationRow("Advanced", "Amount, label and a new address", AppIcons.Settings, isOpen = isAdvanced) { isAdvanced = !isAdvanced }
    }
    if (isAdvanced) ReceiveOptions(ui, wallet)
}

@Composable
private fun ReceiveOptions(ui: Ui, wallet: Wallet) {
    var label by rememberSaveable { mutableStateOf("") }
    var amount by rememberSaveable { mutableStateOf("") }
    val denomination = ui.state.settings.denomination
    val unit = denomination.unit(wallet.network)
    val isAmountValid = amount.isEmpty() || AmountFormat.parse(amount, denomination) != null
    AppTextField(
        amount, { amount = it }, "Amount (optional)", unit = unit, technical = true,
        keyboardType = amountKeyboard(denomination),
        error = if (isAmountValid) null else "Enter an amount in $unit",
    )
    AppTextField(label, { label = it.take(60) }, "Label (optional)", support = "Only you see this")
    SecondaryButton("Use a new address", { ui.act(DemoAction.NextAddress(wallet.id)) })
    BodyText("Use each address once. Reusing one lets others link your payments.")
}

fun amountKeyboard(denomination: Denomination) =
    if (denomination == Denomination.Btc) KeyboardType.Decimal
    else KeyboardType.Number

@Composable
fun TransactionScreen(ui: Ui, wallet: Wallet, transaction: Transaction) =
    DetailScreen(
        ui, if (transaction.isIncoming) "Received" else "Sent",
        header = {
            BalanceHeader(
                if (transaction.isIncoming) "Added to ${wallet.name}" else "Left ${wallet.name}, fee included",
                transaction.net, Sats.Zero,
            )
        },
    ) {
        var isLabelling by remember { mutableStateOf(false) }
        val (status, tone) = transactionStatus(transaction)
        AppCard {
            DetailRow("Status") { StatusLabel(status, tone) }
            RowDivider()
            NavigationRow("Label", transaction.label.ifEmpty { "Add a label" }, AppIcons.Edit) { isLabelling = true }
            RowDivider()
            DetailRow("Network", wallet.network.title)
            RowDivider()
            DetailRow("Time", dateTime(transaction.timestamp))
            RowDivider()
            DetailRow("Block", transaction.blockHeight?.toString() ?: "Not in a block yet", technical = true)
            RowDivider()
            DetailRow("Transaction ID (sample)", transaction.id, technical = true)
        }
        transaction.proposalId?.let { id ->
            AppCard { NavigationRow("Open the proposal", "Who approved and signed", AppIcons.Document) { ui.go(Route.ProposalReview(id)) } }
        }
        TransactionParts("From", transaction.inputs)
        TransactionParts("To", transaction.outputs)
        FeeCard(transaction.fee, transaction.feeRate, transaction.vsize)
        if (isLabelling) {
            TextEntryDialog(
                "Label transaction", "Label", transaction.label, allowEmpty = true,
                onSave = {
                    ui.act(DemoAction.LabelTransaction(wallet.id, transaction.id, it))
                    isLabelling = false
                },
                onDismiss = { isLabelling = false },
            )
        }
    }

@Composable
fun TransactionParts(title: String, parts: List<TxPart>) = Section(title) {
    DividedRows(parts) { part ->
        val owner = when {
            part.isChange -> "Change, back to this wallet"
            part.isOwned -> "This wallet"
            else -> "Someone else"
        }
        Column {
            DetailRow(owner) { BitcoinAddress(part.address) }
            DetailRow("Amount") { BitcoinAmount(part.amount) }
        }
    }
}

@Composable
fun FeeCard(fee: Sats, feeRate: Long, vsize: Long) = Section("Miner fee") {
    DetailRow("Fee") { BitcoinAmount(fee) }
    RowDivider()
    DetailRow("Rate", "$feeRate sat/vB", technical = true)
    RowDivider()
    DetailRow("Size", "$vsize vB", technical = true)
}

/** Actions that don't earn a place on the screen itself. */
@Composable
fun OverflowMenu(label: String, items: List<Pair<String, () -> Unit>>) {
    var isOpen by remember { mutableStateOf(false) }
    Box {
        IconAction(AppIcons.More, label, { isOpen = true })
        DropdownMenu(isOpen, { isOpen = false }, containerColor = AppColors.LightGrey) {
            items.forEach { (title, onClick) ->
                DropdownMenuItem({ Text(title, style = AppType.body) }, {
                    isOpen = false
                    onClick()
                })
            }
        }
    }
}
