package app.phalanx.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PayNymRow
import app.phalanx.designsystem.Pepehash
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.QrCodeView
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.TextEntryDialog
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.copyText
import app.phalanx.model.ActivityGroup
import app.phalanx.model.ActivityTarget
import app.phalanx.model.Contact
import app.phalanx.model.DemoAction
import app.phalanx.model.WalletStage
import app.phalanx.model.activity

@Composable
fun ActivityScreen(ui: Ui) = TopScreen(ui, "Activity") {
    val items = ui.state.activity(ui.now)
    if (items.isEmpty()) {
        EmptyState(AppIcons.Activity, "Nothing yet", "Invitations, proposals and reminders appear here.")
    }
    listOf(
        ActivityGroup.ActionRequired to "Action required",
        ActivityGroup.InProgress to "In progress",
        ActivityGroup.Completed to "Completed",
    ).forEach { (group, title) ->
        val rows = items.filter { it.group == group }
        if (rows.isNotEmpty()) {
            Section(title) {
                DividedRows(rows) { item ->
                    NavigationRow(
                        item.title, "${item.detail}\n${ago(item.timestamp, ui.now)}",
                        when (item.target) {
                            is ActivityTarget.OpenProposal -> AppIcons.Document
                            is ActivityTarget.OpenInvitation -> AppIcons.People
                            is ActivityTarget.OpenSetup -> AppIcons.Wallet
                            ActivityTarget.OpenBackup -> AppIcons.Shield
                        },
                        paymentCode = starter(ui, item.target)?.let(ui.state::paymentCode),
                    ) { ui.go(item.target.route()) }
                }
            }
        }
    }
}

/** The person who began what an activity is about, if someone did. */
private fun starter(ui: Ui, target: ActivityTarget): String? = when (target) {
    is ActivityTarget.OpenProposal -> ui.state.proposal(target.id)?.initiatorId
    is ActivityTarget.OpenInvitation -> ui.state.invitations.find { it.id == target.id }?.fromId
    is ActivityTarget.OpenSetup, ActivityTarget.OpenBackup -> null
}

private fun ActivityTarget.route(): Route = when (this) {
    is ActivityTarget.OpenProposal -> Route.ProposalReview(id)
    is ActivityTarget.OpenInvitation -> Route.InvitationReview(id)
    is ActivityTarget.OpenSetup -> Route.WalletSetup(walletId)
    ActivityTarget.OpenBackup -> Route.Backup
}

@Composable
fun PayNymsScreen(ui: Ui) = TopScreen(ui, "PayNyms") {
    var isAdding by remember { mutableStateOf(false) }
    val contacts = ui.state.contacts.filter { it.youFollow }
    AppCard {
        val identity = ui.state.identity
        if (identity != null) {
            NavigationRow(identity.name, "Your payment code and QR", AppIcons.Person, identity.paymentCode) { ui.go(Route.MyPayNym) }
        } else {
            NavigationRow("Claim your PayNym", "So others can find and invite you", AppIcons.Person) { ui.go(Route.ClaimPayNym) }
        }
    }
    Section("Contacts") {
        if (contacts.isEmpty()) {
            EmptyState(AppIcons.People, "No contacts yet", "Add the people you want to share an account with.")
        }
        DividedRows(contacts) { contact ->
            PayNymRow(contact.name, contact.paymentCode, contact.isVerified, relation(contact)) { ui.go(Route.ContactDetail(contact.id)) }
        }
    }
    PrimaryButton("Add contact", { isAdding = true }, icon = AppIcons.Add)
    if (isAdding) {
        TextEntryDialog(
            "Add a sample contact", "Name", "",
            onSave = {
                ui.act(DemoAction.AddContact(it.take(40)))
                isAdding = false
            },
            onDismiss = { isAdding = false },
        )
    }
}

private fun relation(contact: Contact) = when {
    contact.youFollow && contact.followsYou -> "You follow each other"
    contact.youFollow -> "You follow them"
    contact.followsYou -> "They follow you"
    else -> "Not a contact"
}

@Composable
private fun PaymentCode(code: String) {
    val context = LocalContext.current
    AppCard { DetailRow("Payment code (sample)", code, technical = true) }
    SecondaryButton("Copy payment code", { copyText(context, "Sample payment code", code) }, icon = AppIcons.Copy)
}

@Composable
fun MyPayNymScreen(ui: Ui) = DetailScreen(ui, "My PayNym", header = ui.state.identity?.let { { Portrait(it.paymentCode) } }) {
    val identity = ui.state.identity
    if (identity == null) {
        EmptyState(AppIcons.Person, "No PayNym yet", "Claim one to share accounts with others.")
        PrimaryButton("Claim a PayNym", { ui.go(Route.ClaimPayNym) })
        return@DetailScreen
    }
    Spacer(Modifier) // Sets the text apart from the header.
    BodyText("Others use this to invite you and check who you are. It can't spend your Bitcoin.")
    QrCodeView(identity.paymentCode, Modifier.align(Alignment.CenterHorizontally))
    AppCard {
        DetailRow("Name", identity.name)
        RowDivider()
        DetailRow("Recovery", "It belongs to your personal wallet and comes back with it")
    }
    PaymentCode(identity.paymentCode)
    BodyText("Your pepehash is made from your payment code, so everyone sees the same one. The demo draws its own frogs. A finished app gets the real ones from the PayNym directory.")
}

@Composable
private fun Portrait(paymentCode: String) = Pepehash(paymentCode, 112.dp, Modifier.padding(top = 8.dp, bottom = 24.dp))

@Composable
fun ContactScreen(ui: Ui, contact: Contact) = DetailScreen(ui, contact.name, header = { Portrait(contact.paymentCode) }) {
    var isVerifying by remember { mutableStateOf(false) }
    var isRemoving by remember { mutableStateOf(false) }
    val shared = ui.state.visibleWallets.filter { wallet -> wallet.members.any { it.id == contact.id } }

    if (contact.isVerified) {
        StatusBanner("Identity verified", "You confirmed this payment code with them.", Tone.Success)
    } else {
        StatusBanner(
            "Not verified", "A public profile doesn't prove who someone is. Compare the code in person or on a call.",
            Tone.Warning, action = "Verify now", onAction = { isVerifying = true },
        )
    }
    QrCodeView(contact.paymentCode, Modifier.align(Alignment.CenterHorizontally))
    PaymentCode(contact.paymentCode)
    Section("Shared accounts") {
        if (shared.isEmpty()) DetailRow("None", "Create an account to share one")
        DividedRows(shared) { wallet ->
            NavigationRow(wallet.name, wallet.threshold.label, AppIcons.Wallet) {
                val isReady = wallet.stage == WalletStage.Ready
                ui.go(if (isReady) Route.WalletDetail(wallet.id) else Route.WalletSetup(wallet.id))
            }
        }
    }
    SecondaryButton("Create a shared account", { ui.go(Route.CreateWallet) }, icon = AppIcons.Add)
    if (contact.youFollow) DestructiveButton("Remove contact", { isRemoving = true })

    if (isVerifying) {
        ConfirmationDialog(
            "Does the code match?", "Only confirm if ${contact.name} read their payment code to you, or you scanned it from their phone.",
            "It matches",
            onConfirm = {
                ui.act(DemoAction.VerifyContact(contact.id))
                isVerifying = false
            },
            onDismiss = { isVerifying = false }, dismiss = "Not yet",
        )
    }
    if (isRemoving) {
        ConfirmationDialog(
            "Remove ${contact.name}?",
            "They leave your contacts, but stay a member of any account you share and can still approve payments.",
            "Remove",
            onConfirm = {
                isRemoving = false
                ui.act(DemoAction.RemoveContact(contact.id))
                ui.back()
            },
            onDismiss = { isRemoving = false }, isDestructive = true,
        )
    }
}
