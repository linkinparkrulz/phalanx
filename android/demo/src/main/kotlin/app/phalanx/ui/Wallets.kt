package app.phalanx.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PepehashGroup
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.ProposalCard
import app.phalanx.designsystem.QrCodeView
import app.phalanx.designsystem.ReorderableRows
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.StatusLabel
import app.phalanx.designsystem.TabItem
import app.phalanx.designsystem.TextEntryDialog
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.TransactionRow
import app.phalanx.designsystem.WalletCard
import app.phalanx.designsystem.copyText
import app.phalanx.model.AmountFormat
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.DemoAction
import app.phalanx.model.Denomination
import app.phalanx.model.MemberState
import app.phalanx.model.PersonalAccount
import app.phalanx.model.Sats
import app.phalanx.model.SetupPath
import app.phalanx.model.Transaction
import app.phalanx.model.TxPart
import app.phalanx.model.Wallet
import app.phalanx.model.WalletStage
import app.phalanx.model.total

/** The accounts on one network. What you can spend alone and what you share are never added up. */
@Composable
fun WalletsScreen(ui: Ui) {
    val state = ui.state
    val personal = state.spendableAccounts
    val shared = state.sharedAccounts
    val isTestnet = state.network.bitcoin == BitcoinNetwork.Testnet
    TopScreen(
        ui, "Accounts", isTitleShown = false,
        header = if (state.personalAccounts.isEmpty()) null else ({
            BalanceHeader(
                if (isTestnet) "Personal test coins, worth nothing" else "Personal balance",
                personal.map { it.confirmed }.total(), personal.map { it.pending }.total(),
            )
        }),
        mainAction = { PrimaryButton("Add account", { ui.go(Route.AddAccount) }, icon = AppIcons.Add) },
    ) {
        BackupNotice(ui)
        Column {
            if (state.personalAccounts.isEmpty()) {
                Section("Personal") {
                    NavigationRow("Create a wallet", "To hold Bitcoin of your own and claim a PayNym", AppIcons.Add) {
                        ui.go(startOf(ui, SetupPath.Create))
                    }
                    RowDivider()
                    NavigationRow("Restore a wallet", "From recovery words or an encrypted backup", AppIcons.Receive) {
                        ui.go(Route.RestoreWallet)
                    }
                }
            } else {
                Section("Personal") { AccountRows(ui, state.personalAccounts) }
            }
            if (shared.isEmpty()) {
                Section("Collaborative") {
                    EmptyState(AppIcons.People, "No shared accounts yet", "Create one with people you trust, or join one they started.")
                }
            } else {
                Section(
                    "Collaborative",
                    trailing = { BitcoinAmount(shared.map { it.confirmed }.total(), color = AppColors.TextSecondary) },
                ) { AccountRows(ui, shared) }
            }
        }
    }
}

@Composable
private fun AccountRows(ui: Ui, accounts: List<Wallet>) = ReorderableRows(
    accounts, { it.id }, onMove = { id, by -> ui.act(DemoAction.MoveWallet(id, by)) },
) { account, modifier ->
    val (status, tone) = walletStatus(ui.state, account)
    WalletCard(
        account.name, account.confirmed, account.pending, account.personal?.policy ?: account.threshold.label,
        account.members.map { ui.state.paymentCode(it.id) }, status, tone,
        onClick = {
            val isUsable = account.stage == WalletStage.Ready
            ui.go(if (isUsable) Route.WalletDetail(account.id) else Route.WalletSetup(account.id))
        },
        modifier,
    )
}

@Composable
fun AddAccountScreen(ui: Ui) = DetailScreen(ui, "Add account") {
    Section("Collaborative") {
        NavigationRow("Create a shared account", "2-of-2, 2-of-3 or 3-of-5, with people you trust", AppIcons.Add) { ui.go(Route.CreateWallet) }
        RowDivider()
        NavigationRow("Join a shared account", "One that someone invited you to", AppIcons.People) { ui.go(Route.JoinWallet) }
        RowDivider()
        NavigationRow("Restore participation", "From the recovery material of a shared account", AppIcons.Shield) { ui.go(startOf(ui, SetupPath.Share)) }
    }
    Section("Personal") {
        if (ui.state.hasPersonalWallet) {
            val taproot = ui.state.personalAccounts.find { it.personal == PersonalAccount.Taproot }
            if (taproot != null && taproot.transactions.isNotEmpty()) {
                DetailRow("Taproot account", "Shown because it has been used")
            } else {
                ToggleRow(
                    "Show the Taproot account", "Mainly for coins you received in another wallet. Deposit is the account to receive with.",
                    taproot != null,
                ) { ui.act(DemoAction.ShowTaproot(it)) }
            }
            RowDivider()
            DetailRow("Legacy and Nested SegWit", "Appear only when they hold coins")
        } else {
            NavigationRow("Create a wallet", "New recovery words, and a passphrase rolled with dice", AppIcons.Add) { ui.go(startOf(ui, SetupPath.Create)) }
            RowDivider()
            NavigationRow("Restore a wallet", "From recovery words or an encrypted backup", AppIcons.Receive) { ui.go(Route.RestoreWallet) }
        }
    }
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
            val rule = when (wallet.personal) {
                null -> "${wallet.threshold.required} of ${wallet.threshold.total} people must approve"
                else -> if (wallet.isSpendable) "${wallet.script.title.substringBefore(" (")}, only you can spend" else "Kept, but Yumitori can't spend it"
            }
            BalanceHeader(rule, wallet.confirmed, wallet.pending)
            if (!wallet.isPersonal) {
                PepehashGroup(wallet.members.map { ui.state.paymentCode(it.id) }, 40.dp, Modifier.padding(bottom = 12.dp))
            }
            AppTabs(WalletTab.entries.map { TabItem(it.title) { tab = it } }, tab.ordinal)
        },
        bottomBar = if (wallet.isSpendable) ({ WalletBar(ui, wallet, WalletPage.History) }) else null,
    ) {
        OfflineBanner(ui)
        if (!wallet.isSpendable) {
            StatusBanner(
                "Made by another app",
                "${wallet.name} coins come from Whirlpool. Yumitori keeps them apart from Deposit. To spend them, use the app they came from.",
                Tone.Info,
            )
        }
        when (tab) {
            WalletTab.History -> WalletHistory(ui, wallet)
            WalletTab.Coins -> WalletCoins(ui, wallet)
            WalletTab.Manage -> AppCard {
                if (!wallet.isPersonal) {
                    NavigationRow("Participants", memberSummary(wallet), AppIcons.People) { ui.go(Route.WalletMembers(wallet.id)) }
                    RowDivider()
                }
                NavigationRow(
                    "Backup",
                    when {
                        wallet.id in ui.state.backup?.covers.orEmpty() -> "In your last backup"
                        wallet.isPersonal -> "Your recovery words restore it"
                        else -> "Not in your last backup"
                    },
                    AppIcons.Shield,
                ) { ui.go(Route.Backup) }
                RowDivider()
                NavigationRow("Account details", "Name, public details and network", AppIcons.Document) { ui.go(Route.WalletInfo(wallet.id)) }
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
        EmptyState(AppIcons.Clock, "No transactions yet", "Payments to and from this account appear here.")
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
        "Losing people can lock the account",
        "If fewer than ${threshold.required} shares or backups survive, nobody can recover the Bitcoin. " +
            "Members can't be replaced yet.",
        Tone.Info,
    )
}

@Composable
fun WalletInfoScreen(ui: Ui, wallet: Wallet) = DetailScreen(ui, "Account details") {
    var isRenaming by remember { mutableStateOf(false) }
    AppCard {
        NavigationRow("Name on this phone", wallet.name, AppIcons.Edit) { isRenaming = true }
        RowDivider()
        if (wallet.personal != null) {
            DetailRow("Type", "Personal, from your recovery words")
            RowDivider()
            DetailRow("Path", wallet.personal!!.path(wallet.network), technical = true)
            RowDivider()
            DetailRow("Network", wallet.network.title)
        } else {
            DetailRow("Approval", "${wallet.threshold.label}, set when the account was created")
            RowDivider()
            DetailRow("Network", "${wallet.network.title}, set when the account was created")
        }
        RowDivider()
        DetailRow("Address type", wallet.script.title)
        RowDivider()
        DetailRow("Fingerprint", wallet.fingerprint, technical = true)
        RowDivider()
        DetailRow("Created", dateTime(wallet.createdAt))
        RowDivider()
        DetailRow("Dojo", ui.state.network.backend.title)
    }
    if (wallet.isPersonal) {
        BodyText("The fingerprint is a sample. In a finished wallet, it shows that you restored the right words and passphrase.")
    } else {
        BodyText("The fingerprint is a sample. In a finished wallet, everyone compares it to confirm that they share the same setup.")
    }
    if (isRenaming) {
        TextEntryDialog(
            "Rename account", "Name on this phone", wallet.name,
            onSave = {
                ui.act(DemoAction.RenameWallet(wallet.id, it))
                isRenaming = false
            },
            onDismiss = { isRenaming = false },
        )
    }
}

@Composable
fun ReceiveScreen(ui: Ui, wallet: Wallet) = DetailScreen(
    ui, wallet.name, bottomBar = { WalletBar(ui, wallet, WalletPage.Receive) },
) {
    if (!wallet.canReceive) {
        EmptyState(AppIcons.Shield, "Can't receive here", if (wallet.isSpendable) "Finish setup and make a backup first." else "Yumitori only keeps these coins. Receive in Deposit instead.")
        if (wallet.isSpendable) PrimaryButton("Open setup", { ui.go(Route.WalletSetup(wallet.id)) })
        return@DetailScreen
    }
    val context = LocalContext.current
    var isAdvanced by rememberSaveable { mutableStateOf(false) }
    var isVerified by rememberSaveable(wallet.receiveIndex) { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp), Alignment.CenterHorizontally) {
        BodyText(if (wallet.isPersonal) "Personal account, ${wallet.script.title.substringBefore(" (")}" else "Shared account, ${wallet.threshold.label}")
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
            if (wallet.isPersonal) "It's the same where I pasted it. Address ${wallet.receiveIndex} on ${wallet.network.title}"
            else "Another participant sees the same address ${wallet.receiveIndex} on ${wallet.network.title}",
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
        if (!transaction.isConfirmed && transaction.proposalId == null) {
            DemoControls("Play the part of the network.") {
                SecondaryButton(
                    "Mine a block", { ui.act(DemoAction.ConfirmTransaction(wallet.id, transaction.id)) }, enabled = ui.state.network.isOnline,
                )
            }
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
            part.isChange -> "Change, back to this account"
            part.isOwned -> "This account"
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
