package app.phalanx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.ParticipantRow
import app.phalanx.designsystem.PayNymRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.StatusLabel
import app.phalanx.designsystem.Tone
import app.phalanx.model.DemoAction
import app.phalanx.model.Invitation
import app.phalanx.model.SetupPath
import app.phalanx.model.Threshold
import app.phalanx.model.Wallet
import app.phalanx.model.WalletStage

private enum class CreateStep { Name, Approval, People, Review }

private fun explain(threshold: Threshold) = when (threshold) {
    Threshold(2, 2) -> "Both of you must approve. If either share and its backup are lost, so is the Bitcoin."
    Threshold(2, 3) -> "Any two of three approve. One person can be away or lose their phone."
    else -> "Any ${threshold.required} of ${threshold.total} approve. Up to ${threshold.total - threshold.required} people can be away."
}

@Composable
fun CreateWalletScreen(ui: Ui) {
    if (ui.state.identity == null) {
        DetailScreen(ui, "Create a shared account") { NeedsPayNym(ui) }
        return
    }
    var step by rememberSaveable { mutableStateOf(CreateStep.Name) }
    var name by rememberSaveable { mutableStateOf("") }
    var thresholdIndex by rememberSaveable { mutableStateOf(1) }
    var picked by rememberSaveable { mutableStateOf(listOf<String>()) }
    var understands by rememberSaveable { mutableStateOf(false) }
    val threshold = Threshold.supported[thresholdIndex]
    val needed = threshold.total - 1
    val goBack = { if (step == CreateStep.Name) ui.back() else step = CreateStep.entries[step.ordinal - 1] }
    val goOn = { step = CreateStep.entries[step.ordinal + 1] }

    BackHandler(step != CreateStep.Name) { goBack() }
    DetailScreen(ui, "Create a shared account", onBack = { goBack() }) {
        BodyText("Step ${step.ordinal + 1} of ${CreateStep.entries.size}")
        when (step) {
            CreateStep.Name -> {
                AppTextField(name, { name = it.take(40) }, "Account name", support = "Only on this phone. Others can call it something else.")
                AppCard { NavigationRow("Network", networkSummary(ui.state.network.bitcoin), AppIcons.Network) { ui.go(Route.Network) } }
                PrimaryButton("Continue", goOn, enabled = name.isNotBlank())
            }
            CreateStep.Approval -> {
                BodyText("How many people must approve a payment? This can't be changed later.")
                AppCard {
                    DividedRows(Threshold.supported) { option ->
                        ChoiceRow(option.label, explain(option), option == threshold) {
                            thresholdIndex = Threshold.supported.indexOf(option)
                            picked = picked.take(option.total - 1)
                        }
                    }
                }
                PrimaryButton("Continue", goOn)
            }
            CreateStep.People -> {
                BodyText("Choose ${plural(needed, "other person").replace("persons", "people")}. ${picked.size} chosen.")
                AppCard {
                    DividedRows(ui.state.contacts.filter { it.youFollow }) { contact ->
                        CheckRow(
                            contact.name,
                            if (contact.isVerified) "Identity verified" else "Verify their identity in PayNyms first",
                            contact.id in picked,
                            { picked = if (it) picked + contact.id else picked - contact.id },
                            enabled = contact.isVerified && (contact.id in picked || picked.size < needed),
                            paymentCode = contact.paymentCode,
                        )
                    }
                }
                PrimaryButton("Continue", goOn, enabled = picked.size == needed)
            }
            CreateStep.Review -> {
                AppCard {
                    DetailRow("Name", name.trim())
                    RowDivider()
                    DetailRow("Approval", "${threshold.label}. ${explain(threshold)}")
                    RowDivider()
                    DetailRow("Network", ui.state.network.bitcoin.title)
                }
                People(ui, picked)
                AppCard {
                    CheckRow(
                        "I know how recovery works",
                        "At least ${threshold.required} of you must keep your share or its backup",
                        understands, { understands = it },
                    )
                }
                PrimaryButton("Send invitations", {
                    val id = "wallet-${ui.state.sequence}"
                    ui.act(DemoAction.CreateWallet(name, threshold, picked))
                    ui.replace(Route.WalletSetup(id))
                }, enabled = understands)
            }
        }
    }
}

@Composable
fun WalletSetupScreen(ui: Ui, wallet: Wallet) = DetailScreen(ui, wallet.name) {
    var isCancelling by remember { mutableStateOf(false) }
    val isOnline = ui.state.network.isOnline
    OfflineBanner(ui)
    when {
        wallet.hasDecline -> StatusBanner(
            "Setup stopped", "Someone declined. Cancel this setup and start again with other people.", Tone.Error,
        )
        wallet.stage == WalletStage.Inviting -> StatusBanner(
            "Waiting for participants", "Everyone has to accept before the account can be set up.", Tone.Neutral,
        )
        wallet.stage == WalletStage.Agreeing -> StatusBanner(
            "Agreeing on the setup", "Each phone checks that everyone has the same people, approval rule and network.", Tone.Info,
        )
        wallet.stage == WalletStage.NeedsBackup -> StatusBanner(
            "New backup required", "The account can't receive Bitcoin until a backup holds your share. Your recovery words can't restore it.", Tone.Warning,
        )
        else -> StatusBanner("Account ready", "Setup is finished and your backup covers it.", Tone.Success)
    }
    Section("Participants") {
        DividedRows(wallet.members) { member ->
            val (status, tone) = memberStatus(member.state)
            ParticipantRow(ui.state.memberName(member.id), ui.state.paymentCode(member.id), null, status, tone)
        }
    }
    Section("Steps") {
        SetupStep("Everyone accepts", wallet.stage > WalletStage.Inviting)
        RowDivider()
        SetupStep("Phones agree on one setup", wallet.stage > WalletStage.Agreeing)
        RowDivider()
        SetupStep("Your backup covers it", wallet.stage == WalletStage.Ready)
    }
    when (wallet.stage) {
        WalletStage.Inviting, WalletStage.Agreeing -> {
            if (!wallet.hasDecline) {
                DemoControls("Play the part of the other participants.") {
                    SecondaryButton(
                        if (wallet.stage == WalletStage.Inviting) "Next person accepts" else "Finish agreeing",
                        { ui.act(DemoAction.AdvanceSetup(wallet.id)) }, enabled = isOnline,
                    )
                    if (wallet.stage == WalletStage.Inviting) {
                        SecondaryButton("Next person declines", { ui.act(DemoAction.SimulateDecline(wallet.id)) }, enabled = isOnline)
                    }
                }
            }
            DestructiveButton("Cancel setup", { isCancelling = true })
        }
        WalletStage.NeedsBackup -> PrimaryButton("Back up now", { ui.go(Route.Backup) })
        WalletStage.Ready -> PrimaryButton("Open account", { ui.replace(Route.WalletDetail(wallet.id)) })
    }
    if (isCancelling) {
        ConfirmationDialog(
            "Cancel setup?", "The account is removed from this phone. It holds no Bitcoin.", "Cancel setup",
            onConfirm = {
                isCancelling = false
                ui.restart(Route.Wallets)
                ui.act(DemoAction.CancelSetup(wallet.id))
            },
            onDismiss = { isCancelling = false }, isDestructive = true,
        )
    }
}

/** Others find and check you by your PayNym, and it comes from a personal wallet. */
@Composable
private fun NeedsPayNym(ui: Ui) {
    EmptyState(AppIcons.Person, "You need a PayNym first", "The others use it to invite you and to check that it's really you.")
    if (ui.state.hasPersonalWallet) {
        PrimaryButton("Claim a PayNym", { ui.go(Route.ClaimPayNym) })
    } else {
        BodyText("A PayNym comes from your personal wallet. That wallet can stay empty.")
        PrimaryButton("Create a wallet", { ui.go(startOf(ui, SetupPath.Create)) })
        SecondaryButton("Restore a wallet", { ui.go(Route.RestoreWallet) })
    }
}

@Composable
private fun SetupStep(title: String, isDone: Boolean) =
    ParticipantRowLike(title, if (isDone) "Done" to Tone.Success else "Not yet" to Tone.Neutral)

@Composable
private fun ParticipantRowLike(title: String, status: Pair<String, Tone>) = DetailRow(title) {
    StatusLabel(status.first, status.second)
}

/** Who else will hold a share, before you commit to a wallet with them. */
@Composable
private fun People(ui: Ui, ids: List<String>) = Section("With you in this account") {
    DividedRows(ids) { PayNymRow(ui.state.memberName(it), ui.state.paymentCode(it), ui.state.contact(it)?.isVerified == true, relation = null) }
}

@Composable
fun JoinWalletScreen(ui: Ui) = DetailScreen(ui, "Join a shared account") {
    if (ui.state.identity == null) {
        NeedsPayNym(ui)
        return@DetailScreen
    }
    BodyText("Invitations arrive from people you've exchanged PayNyms with.")
    if (ui.state.visibleInvitations.isEmpty()) {
        EmptyState(AppIcons.People, "No invitations", "Ask the person setting up the account to invite your PayNym.")
    } else {
        AppCard {
            DividedRows(ui.state.visibleInvitations) {
                NavigationRow(it.walletName, "${it.threshold.label}, from ${ui.state.memberName(it.fromId)}", paymentCode = ui.state.paymentCode(it.fromId)) {
                    ui.go(Route.InvitationReview(it.id))
                }
            }
        }
    }
    SecondaryButton("Show my PayNym", { ui.go(Route.MyPayNym) }, icon = AppIcons.Qr)
}

@Composable
fun InvitationScreen(ui: Ui, invitation: Invitation) = DetailScreen(ui, "Invitation") {
    AppCard {
        DetailRow("Account", invitation.walletName)
        RowDivider()
        DetailRow("Network", invitation.network.title)
        RowDivider()
        DetailRow("From", "${ui.state.memberName(invitation.fromId)}, ${dateTime(invitation.receivedAt)}")
        RowDivider()
        DetailRow("Approval", "${invitation.threshold.label}. ${explain(invitation.threshold)}")
    }
    People(ui, invitation.memberIds)
    BodyText("Joining means keeping a share safe and backing it up. You can't be replaced later.")
    PrimaryButton("Accept", {
        val id = "wallet-${ui.state.sequence}"
        ui.act(DemoAction.AcceptInvitation(invitation.id))
        ui.replace(Route.WalletSetup(id))
    }, enabled = ui.state.network.isOnline)
    DestructiveButton("Decline", {
        ui.back()
        ui.act(DemoAction.DeclineInvitation(invitation.id))
    }, enabled = ui.state.network.isOnline)
}
