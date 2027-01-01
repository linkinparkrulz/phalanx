package app.phalanx.dojotest

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ConfirmationDialog
import app.phalanx.designsystem.DestructiveButton
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PayNymPicture
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.DojoStatus
import app.phalanx.dojo.Listing
import app.phalanx.dojo.Listings
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.Reach
import app.phalanx.dojo.TorState
import app.phalanx.model.AmountFormat
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.Denomination
import app.phalanx.model.Sats

const val NOTICE = "Dojo test · Testnet only"

class Actions(
    val pairText: (String) -> Unit = {},
    val pair: (Pairing) -> Unit = {},
    val openDojoBay: () -> Unit = {},
    val choose: (Listing) -> Unit = {},
    val back: () -> Unit = {},
    val checkAgain: () -> Unit = {},
    val checkReach: () -> Unit = {},
    val lookUp: (String) -> Unit = {},
    val broadcast: (String) -> Unit = {},
    val cancel: () -> Unit = {},
    val forget: () -> Unit = {},
) {
    constructor(model: DojoTestModel) : this(
        model::pair, model::pair, model::openDojoBay, model::choose, model::back, model::checkAgain,
        model::checkReach, model::lookUp, model::broadcast, model::cancel, model::forget,
    )
}

@Composable
fun TestApp(screen: Screen, actions: Actions) {
    val list = screen.listings
    val chosen = screen.chosen
    when {
        list == null -> HomeScreen(screen, actions)
        chosen == null -> DojoBayScreen(list, screen.owners, actions)
        else -> ChosenScreen(chosen, screen.owners[chosen.ownerCode], list.isNameShared(chosen), actions)
    }
}

@Composable
private fun HomeScreen(screen: Screen, actions: Actions) = AppScaffold(title = "Yumitori Dojo test", navigation = null) {
    Progress(screen, actions)
    if (screen.dojo == null) {
        if (screen.busy == null) Choose(actions)
    } else {
        Connection(screen, actions)
        if (screen.busy == null && screen.status != null) {
            Addresses(screen, actions)
            Broadcast(screen, actions)
        }
        Forget(actions)
    }
}

@Composable
private fun ColumnScope.Progress(screen: Screen, actions: Actions) {
    screen.problem?.let { StatusBanner("That didn't work", it, Tone.Error) }
    val busy = screen.busy ?: return
    // Tor comes first, so its progress is what there is to see until it is connected.
    LoadingState(if (screen.tor is TorState.Starting) "Connecting to Tor, ${screen.tor.percent}%" else busy)
    SecondaryButton("Stop", actions.cancel)
}

@Composable
private fun ColumnScope.Choose(actions: Actions) {
    BodyText(
        "A Dojo is a Bitcoin server that tells a wallet about its payments. This app connects to one on testnet, " +
            "always through Tor. It has no wallet keys, so it can look but not spend.",
    )
    PrimaryButton("Choose from Dojo Bay", actions.openDojoBay)
    BodyText("Or use your own Dojo: in its maintenance tool, open Pairing, copy the text and paste it here.")
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(text, { text = it }, "Pairing details", technical = true, singleLine = false)
    SecondaryButton("Connect", { actions.pairText(text) }, enabled = text.isNotBlank())
}

@Composable
private fun ColumnScope.Connection(screen: Screen, actions: Actions) {
    val status = screen.status
    Section("Connection") {
        DetailRow("Tor", screen.tor.title())
        DetailRow("Dojo", screen.dojo.orEmpty(), technical = true)
        if (status != null) {
            DetailRow("API key", "Accepted")
            DetailRow("Network", "Testnet4, confirmed")
            DetailRow("Newest block", "${status.blockHeight}, ${age(status)}")
            DetailRow("Dojo version", status.version ?: "Not reported")
            DetailRow("Soroban", screen.soroban.title())
        }
    }
    if (screen.busy != null) return
    if (status != null && status.hoursOld() >= 3) {
        StatusBanner("This Dojo may be behind", "Its newest block came ${age(status)}. Recent payments could be missing.", Tone.Warning)
    }
    SecondaryButton("Check again", actions.checkAgain)
    if (screen.soroban != SorobanCheck.Answers) return
    Section("Messages between phones") {
        NavigationRow(
            "Test messages between Dojos",
            "Leaves a random note on this Dojo's Soroban and looks for it on others",
            icon = AppIcons.Share,
            onClick = actions.checkReach,
        )
    }
    when (screen.reach) {
        null -> Unit
        Reach.Arrives -> StatusBanner("Messages reach other Dojos", "People using different Dojos can exchange messages.", Tone.Success)
        Reach.DoesNotArrive ->
            StatusBanner("Messages stay on this Dojo", "It looks cut off from the others. Try again later, or use another Dojo.", Tone.Warning)
        Reach.NoOthers -> StatusBanner("Nothing to compare with", "No other Dojo's Soroban could be reached.", Tone.Info)
    }
}

private fun TorState.title() = when (this) {
    TorState.Off -> "Off"
    is TorState.Starting -> "Connecting, $percent%"
    is TorState.On -> "Connected"
    is TorState.Stuck -> "Couldn't start"
}

private fun SorobanCheck?.title() = when (this) {
    null -> "Checking"
    SorobanCheck.Answers -> "Answers"
    SorobanCheck.NotShared -> "Not shared by this Dojo"
    is SorobanCheck.Failed -> "Doesn't work: ${problem.text}"
}

private fun DojoStatus.minutesOld() = ((System.currentTimeMillis() / 1000 - blockTime) / 60).coerceAtLeast(0)

private fun DojoStatus.hoursOld() = minutesOld() / 60

private fun age(status: DojoStatus) = when (val minutes = status.minutesOld()) {
    0L -> "just now"
    1L -> "1 minute ago"
    in 2..119 -> "$minutes minutes ago"
    in 120..2879 -> "${minutes / 60} hours ago"
    else -> "${minutes / 1440} days ago"
}

@Composable
private fun ColumnScope.Addresses(screen: Screen, actions: Actions) {
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(
        text, { text = it }, "Testnet addresses", technical = true, singleLine = false,
        support = "The Dojo's owner can see which addresses you look up.",
    )
    PrimaryButton("Look up", { actions.lookUp(text) }, enabled = text.isNotBlank())
    for (report in screen.reports) Report(report)
}

@Composable
private fun Report(report: AddressReport) = Section(report.address.let { "${it.take(10)}…${it.takeLast(6)}" }) {
    when (report) {
        is AddressReport.Used -> {
            DetailRow("Balance", amount(report.sats))
            DetailRow("Transactions", "${report.transactions}")
            for (coin in report.coins) {
                val state = if (coin.confirmations > 0) "${coin.confirmations} confirmations" else "not confirmed yet"
                DetailRow("${amount(coin.sats)}, $state", "${coin.txid}:${coin.output}", technical = true)
            }
        }
        is AddressReport.NeverUsed -> DetailRow("Balance", "Never used")
        is AddressReport.Unknown ->
            DetailRow("Balance", "Unknown. This Dojo can't look it up right now, which doesn't mean it is empty.")
    }
}

private fun amount(sats: Long) =
    "${AmountFormat.format(Sats(sats), Denomination.Btc)} ${Denomination.Btc.unit(BitcoinNetwork.Testnet)}"

@Composable
private fun ColumnScope.Broadcast(screen: Screen, actions: Actions) {
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(
        text, { text = it }, "Signed transaction", technical = true, singleLine = false,
        support = "Made and signed in another wallet, in hex.",
    )
    PrimaryButton("Send to the network", { actions.broadcast(text) }, enabled = text.isNotBlank())
    screen.sentTxid?.let { StatusBanner("Sent", "The Dojo passed it on. Its ID is $it", Tone.Success) }
}

@Composable
private fun Forget(actions: Actions) {
    var isAsking by rememberSaveable { mutableStateOf(false) }
    DestructiveButton("Forget this Dojo", { isAsking = true })
    if (isAsking) {
        ConfirmationDialog(
            title = "Forget this Dojo?",
            text = "Its pairing details are deleted from this phone. The Dojo itself isn't changed.",
            confirm = "Forget",
            onConfirm = { isAsking = false; actions.forget() },
            onDismiss = { isAsking = false },
            isDestructive = true,
        )
    }
}

@Composable
private fun DojoBayScreen(list: Listings, owners: Map<String, Owner>, actions: Actions) = AppScaffold(
    title = "Dojo Bay",
    navigation = { IconAction(AppIcons.Back, "Back", actions.back) },
) {
    BodyText("People share these Dojos. Whoever runs one can see the addresses you look up, but can't take coins.")
    if (list.testnet.isEmpty()) {
        StatusBanner("No testnet Dojos right now", "Dojo Bay lists ${list.mainnetCount} for mainnet, which this app doesn't use.", Tone.Info)
    } else {
        Section("Testnet") {
            for (listing in list.testnet) {
                val owner = owners[listing.ownerCode]
                NavigationRow(
                    listing.title(),
                    listOfNotNull(
                        "Signed by ${owner?.name ?: listing.shortCode()}",
                        listing.state(),
                        listing.country,
                        "Another owner uses this name too".takeIf { list.isNameShared(listing) },
                    ).joinToString(" · "),
                    leading = { PayNymPicture(owner?.picture, 40.dp) },
                    onClick = { actions.choose(listing) },
                )
            }
        }
    }
    if (list.refusedCount > 0) BodyText("Hidden because their signatures or details aren't valid: ${list.refusedCount}")
}

@Composable
private fun ChosenScreen(listing: Listing, owner: Owner?, isNameShared: Boolean, actions: Actions) = AppScaffold(
    title = "Use this Dojo?",
    navigation = { IconAction(AppIcons.Back, "Back", actions.back) },
) {
    PayNymPicture(owner?.picture, 112.dp, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp, bottom = 16.dp))
    if (isNameShared) {
        StatusBanner("Two owners use this name", "Another listing has the same name but a different owner. Check the full payment code.", Tone.Warning)
    }
    Section("Signed by") {
        DetailRow("PayNym", owner?.name ?: if (owner == null) "Looking it up" else "Not found")
        DetailRow("Payment code", listing.ownerCode.chunked(4).joinToString(" "), technical = true)
    }
    if (owner != null && owner.name == null) BodyText("PayNym has no name for this code, or couldn't be reached through Tor.")
    Section("Dojo") {
        DetailRow("Name", listing.title())
        listing.country?.let { DetailRow("Country", it) }
        DetailRow("State", listing.state())
        DetailRow("Address", listing.pairing.label, technical = true)
    }
    BodyText(
        "The signature proves that this payment code's owner signed the Dojo's address and key. The Dojo's name, country " +
            "and state come from Dojo Bay. The PayNym name and picture come from paynym.rs.",
    )
    PrimaryButton("Connect to this Dojo", { actions.pair(listing.pairing) })
}

private fun Listing.title() = name ?: "Unnamed"

private fun Listing.state() = if (isUp) "Running" else "Reported down"

private fun Listing.shortCode() = "${ownerCode.take(8)}…${ownerCode.takeLast(4)}"
