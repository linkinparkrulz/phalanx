package app.phalanx.signingtest

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.signer.KeyProtection
import app.phalanx.signer.Stage

const val NOTICE = "Signing test · Don't send coins here"

class Actions(
    val create: (threshold: Int, count: Int) -> Unit = { _, _ -> },
    val confirmCodes: () -> Unit = {},
    val propose: (List<String>) -> Unit = {},
    val approve: (member: String, id: String) -> Unit = { _, _ -> },
    val clearPayments: () -> Unit = {},
    val tryOldCopy: () -> Unit = {},
    val recover: () -> Unit = {},
    val replacePhone: () -> Unit = {},
    val showWords: (String) -> Unit = {},
    val delete: () -> Unit = {},
) {
    constructor(model: SigningTestModel) : this(
        model::create, model::confirmCodes, model::propose, model::approve, model::clearPayments,
        model::tryOldCopy, model::recover, model::replacePhone, model::showWords, model::delete,
    )
}

private fun String.name() = replaceFirstChar(Char::uppercase)

private fun List<String>.names() = if (size < 2) joinToString() else dropLast(1).joinToString { it.name() } + " and " + last().name()

@Composable
fun PracticeScreen(screen: Screen, actions: Actions) = AppScaffold(title = "Yumitori signing test", navigation = null) {
    screen.problem?.let { StatusBanner("That didn't work", it, Tone.Error) }
    val wallet = screen.wallet
    when {
        // One thing at a time: the buttons come back when it's done.
        screen.busy != null -> LoadingState(screen.busy)
        screen.isBroken -> BodyText("The practice wallet from last time can't be opened. Delete it to start again.")
        wallet == null -> Start(actions)
        else -> Opened(screen, wallet, actions)
    }
    if (screen.busy == null && (wallet != null || screen.isBroken)) DeleteWallet(actions)
    screen.protection?.let {
        Section("This phone") {
            DetailRow("Storage keys", if (it == KeyProtection.SecureHardware) "In secure hardware" else "In software only")
        }
    }
}

@Composable
private fun ColumnScope.Start(actions: Actions) {
    BodyText(
        "This makes a practice wallet with real keys and real signatures. Everyone in it lives on this phone, " +
            "each with their own encrypted storage. The app has no internet access.",
    )
    val sizes = listOf(2 to 2, 2 to 3, 3 to 5)
    var choice by rememberSaveable { mutableStateOf(1) }
    Section("Wallet size") {
        sizes.forEachIndexed { i, (threshold, count) ->
            ChoiceRow("$threshold of $count", "$count people, $threshold must approve", choice == i) { choice = i }
        }
    }
    PrimaryButton("Make practice wallet", { sizes[choice].let { (threshold, count) -> actions.create(threshold, count) } })
}

@Composable
private fun ColumnScope.Opened(screen: Screen, wallet: Wallet, actions: Actions) {
    val stages = wallet.members.map { it.stage }
    val failed = stages.firstNotNullOfOrNull { it as? Stage.Failed }
    when {
        failed != null -> StatusBanner("The setup failed", failed.reason, Tone.Error)
        stages.all { it is Stage.CompareCode } -> CompareCodes(wallet, actions)
        wallet.address != null -> Ready(screen, wallet, actions)
        else -> BodyText("The setup was interrupted. Delete this wallet and make a new one.")
    }
}

@Composable
private fun CompareCodes(wallet: Wallet, actions: Actions) {
    Section("Compare the code") {
        for (member in wallet.members) {
            DetailRow(member.name.name(), (member.stage as Stage.CompareCode).code, technical = true)
        }
    }
    BodyText("On separate phones, people read this code to each other. A different code means someone interfered with the setup.")
    PrimaryButton("They all match", actions.confirmCodes)
}

@Composable
private fun ColumnScope.Ready(screen: Screen, wallet: Wallet, actions: Actions) {
    screen.recovery?.let { result ->
        if (result.isSameWallet) {
            StatusBanner(
                "Wallet rebuilt",
                "Everything was deleted. The words of ${result.members.names()} brought back the same addresses.",
                Tone.Success,
            )
        } else {
            StatusBanner("The rebuilt wallet is different", "Its addresses changed. Please report this.", Tone.Error)
        }
    }
    Payment(wallet, actions)
    Section("Safety checks") {
        NavigationRow(
            "Try an old copy",
            "Signs, then puts back ${wallet.members.first().name.name()}'s files from before",
            icon = AppIcons.Shield,
            onClick = actions.tryOldCopy,
        )
        NavigationRow(
            "Lose ${wallet.members.last().name.name()}'s phone",
            "Restores it from its own backup, while the others keep their phones",
            icon = AppIcons.Person,
            onClick = actions.replacePhone,
        )
        NavigationRow(
            "Delete and rebuild from words",
            "Uses the backup words of ${wallet.members.takeLast(wallet.threshold).map { it.name }.names()}",
            icon = AppIcons.Document,
            onClick = actions.recover,
        )
    }
    screen.oldCopy?.let { OldCopyBanner(it) }
    screen.replacement?.let { ReplacementBanner(it) }
    Section("Members") {
        for (member in wallet.members) {
            // The first key was made with the wallet; every signature replaces it.
            val count = member.generation - 1
            NavigationRow(
                member.name.name(),
                "Storage key replaced ${if (count == 1L) "once" else "$count times"}. Tap to see the backup words.",
                icon = AppIcons.Person,
                onClick = { actions.showWords(member.name) },
            )
        }
    }
    Section("Wallet") {
        DetailRow("Approvals needed", "${wallet.threshold}")
        DetailRow("Network", "Testnet4")
        DetailRow("First address", wallet.address.orEmpty(), technical = true)
        DetailRow("Descriptor", wallet.descriptor.orEmpty(), technical = true)
    }
    BodyText("This app can't see or send coins, so don't pay to this address.")
}

@Composable
private fun ColumnScope.Payment(wallet: Wallet, actions: Actions) {
    val payment = wallet.payment
    if (payment == null) {
        val signers = wallet.members.take(wallet.threshold).map { it.name }
        BodyText("The wallet is ready. Try a payment that spends a made-up coin: the signature is real, but no network accepts it.")
        PrimaryButton("Start a payment", { actions.propose(signers) })
        return
    }
    val proposal = payment.proposal
    val signed = proposal.signedTx
    if (signed != null) {
        StatusBanner("Valid signature", "${proposal.signers.names()} signed it together.", Tone.Success)
    }
    Section("Practice payment") {
        DetailRow("Pays", "${proposal.outputs.first().sats} sats")
        DetailRow("Fee", "${proposal.feeSats} sats")
        DetailRow("Transaction", proposal.txid, technical = true)
        if (signed != null) DetailRow("Signed transaction", signed, technical = true)
        for (signer in proposal.signers) {
            DetailRow(signer.name(), if (signer in payment.approved) "Approved" else "Not yet")
        }
    }
    if (signed == null) {
        proposal.signers.firstOrNull { it !in payment.approved }?.let { next ->
            PrimaryButton("Approve as ${next.name()}", { actions.approve(next, proposal.id) })
        }
    }
    SecondaryButton(if (signed == null) "Cancel the payment" else "Clear the payment", actions.clearPayments)
}

@Composable
private fun OldCopyBanner(result: OldCopyResult) = if (result.wasRefused && result.stillWorks) {
    StatusBanner("The old copy was refused", "${result.member.name()}'s current files still sign.", Tone.Success)
} else {
    StatusBanner(
        "This phone failed the check",
        if (result.wasRefused) "The current files stopped signing. Please report this." else "The old copy opened. Please report this.",
        Tone.Error,
    )
}

@Composable
private fun ReplacementBanner(result: ReplacementResult) = if (result.isSameWallet && result.codes.size == 1) {
    StatusBanner(
        "${result.member.name()} is back on a new phone",
        "Every phone showed the code ${result.codes.single()}. The addresses are the same.",
        Tone.Success,
    )
} else {
    StatusBanner("The new phone wasn't accepted", "Please report this.", Tone.Error)
}

@Composable
private fun DeleteWallet(actions: Actions) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    DestructiveButton("Delete practice wallet", { isAsking = true })
    if (isAsking) {
        ConfirmationDialog(
            title = "Delete the practice wallet?",
            text = "Its keys are destroyed for good.",
            confirm = "Delete",
            onConfirm = { isAsking = false; actions.delete() },
            onDismiss = { isAsking = false },
            isDestructive = true,
        )
    }
}

@Composable
fun WordsScreen(words: Words, back: () -> Unit) = AppScaffold(
    title = "${words.member.name()}'s backup words",
    navigation = { IconAction(AppIcons.Back, "Back", back) },
) {
    BodyText("With enough members' words, anyone can spend everything. Screenshots are blocked here.")
    Section("Share number ${words.shareNumber}") {
        words.words.chunked(5).forEachIndexed { row, five ->
            DetailRow("${row * 5 + 1} to ${row * 5 + five.size}", five.joinToString(" "), technical = true)
        }
    }
}
