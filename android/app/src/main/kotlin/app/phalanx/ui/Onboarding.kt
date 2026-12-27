package app.phalanx.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.Pepehash
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.R as DesignR
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.model.Backend
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.DemoAction
import app.phalanx.model.SampleData
import app.phalanx.model.Scenario
import app.phalanx.model.SetupPath

@Composable
fun WelcomeScreen(ui: Ui) = AppScaffold(
    "Phalanx",
    navigation = null,
    isTitleShown = false,
    actions = { IconAction(AppIcons.Network, "Network settings", { ui.go(Route.OnboardingNetwork) }) },
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(DesignR.drawable.logo), contentDescription = null, Modifier.size(112.dp))
        Text(
            "PHALANX",
            Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
            style = AppType.mainBalance.copy(letterSpacing = 0.12.em),
            color = AppColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            "Collective defence. Individual sovereignty.",
            style = AppType.body,
            color = AppColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
    AppCard {
        NavigationRow("Create a wallet", "New recovery words, and a passphrase rolled with dice", AppIcons.Add) {
            ui.go(startOf(ui, SetupPath.Create))
        }
        RowDivider()
        NavigationRow("Restore a wallet", "From recovery words or an encrypted backup", AppIcons.Receive) {
            ui.go(Route.RestoreWallet)
        }
        RowDivider()
        NavigationRow("Restore collaborative participation", "Your share of an account you hold with others", AppIcons.People) {
            ui.go(startOf(ui, SetupPath.Share))
        }
    }
    Section("In this demo", color = AppColors.TextSecondary) {
        NavigationRow("Explore with sample wallets", "Skip setup and look around", AppIcons.Wallet) {
            ui.act(DemoAction.LoadScenario(Scenario.Standard))
            ui.restart(Route.Wallets)
        }
    }
}

/** Where a path begins. Someone who already uses the app has secured it. */
fun startOf(ui: Ui, path: SetupPath) = if (ui.state.isSetUp) afterSecuring(path) else Route.SecureApp(path)

private fun afterSecuring(path: SetupPath) =
    if (path == SetupPath.Create) Route.RecoveryWords(isOnboarding = true) else Route.EnterRecovery(path)

@Composable
fun SecureAppScreen(ui: Ui, path: SetupPath) = DetailScreen(ui, "Secure the app") {
    BodyText("Anyone holding your unlocked phone could open Phalanx. App lock asks for your fingerprint or PIN first.")
    AppCard {
        ToggleRow("App lock", "Use your fingerprint or PIN. The demo doesn't lock yet.", ui.state.settings.appLock) {
            ui.act(DemoAction.SetAppLock(it))
        }
    }
    PrimaryButton("Continue", { ui.go(afterSecuring(path)) })
}

private val wordsToCheck = listOf(3, 7, 11)

@Composable
fun RecoveryWordsScreen(ui: Ui, isOnboarding: Boolean) {
    var isChecking by rememberSaveable { mutableStateOf(false) }
    BackHandler(isChecking) { isChecking = false }
    if (isChecking) {
        CheckWords(ui, { isChecking = false }) {
            if (isOnboarding) ui.replace(Route.Passphrase(isOnboarding = true)) else ui.back()
        }
    } else {
        ShowWords(ui) { isChecking = true }
    }
}

@Composable
private fun ShowWords(ui: Ui, onContinue: () -> Unit) = DetailScreen(ui, "Recovery words") {
    var hasWritten by rememberSaveable { mutableStateOf(false) }
    BodyText("A finished app shows 12 recovery words here. The demo shows placeholders, because it has no real key.")
    AppCard {
        Text(
            (1..12).chunked(2).joinToString("\n") { row -> row.joinToString("   ") { "${it.toString().padStart(2)}. sample" } },
            Modifier.padding(16.dp), style = AppType.amount, color = AppColors.TextPrimary,
        )
    }
    StatusBanner(
        "They don't restore collaborative signing",
        "With your passphrase, these words bring back your personal accounts and PayNym. Your part in shared accounts needs a Phalanx backup.",
        Tone.Warning,
    )
    AppCard { CheckRow("I wrote the words down", "On paper, kept somewhere safe", hasWritten, { hasWritten = it }) }
    PrimaryButton("Check them", onContinue, enabled = hasWritten)
}

@Composable
private fun CheckWords(ui: Ui, onBack: () -> Unit, onDone: () -> Unit) = DetailScreen(ui, "Check your words", onBack) {
    BodyText("A finished app asks you to pick a few of the words from your paper. Here every word is the same, so there's nothing to get wrong.")
    AppCard { DividedRows(wordsToCheck) { DetailRow("Word $it", "sample", technical = true) } }
    PrimaryButton("They match", onDone)
}

@Composable
fun ChooseDojoScreen(ui: Ui, path: SetupPath) = DetailScreen(ui, "Choose a Dojo") {
    BodyText("A Dojo is the server that reads the blockchain for you. All traffic to it goes through Tor.")
    BackendChoice(ui)
    if (path.isNetworkChosen) BitcoinNetworkChoice(ui)
    BodyText("You can switch Dojo at any time. The app never changes server on its own.")
    PrimaryButton(if (path == SetupPath.Create) "Create wallet" else "Find my accounts", {
        ui.act(DemoAction.FinishSetup(path))
        // The overview goes underneath, so Back can't return to a setup that is over.
        ui.restart(Route.Wallets)
        ui.go(if (path == SetupPath.Create) Route.ClaimPayNym else Route.AccountsFound(path))
    })
}

@Composable
fun ClaimPayNymScreen(ui: Ui) = DetailScreen(ui, "Claim your PayNym") {
    Pepehash(SampleData.identity.paymentCode, 112.dp, Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp))
    BodyText(
        "A PayNym is a public payment code from your personal wallet. Friends use it to find you, pay you and " +
            "invite you to shared accounts. It can't spend your Bitcoin.",
    )
    StatusBanner(
        "Claiming makes it public",
        "Your payment code goes into the PayNym directory, where anyone can look it up. The demo sends nothing.",
        Tone.Info,
    )
    PrimaryButton("Claim sample PayNym", {
        ui.act(DemoAction.ClaimPayNym)
        ui.back()
    })
    SecondaryButton("Not now", ui.back)
    BodyText("You can claim it later under PayNyms. You need it before you can share an account.")
}

@Composable
fun OnboardingNetworkScreen(ui: Ui) = DetailScreen(ui, "Network") {
    BitcoinNetworkChoice(ui)
    BodyText("A Dojo is the server that reads the blockchain for you. All traffic to it goes through Tor.")
    BackendChoice(ui)
    BodyText("You can switch at any time. The app never changes server on its own.")
    PrimaryButton("Save", ui.back)
}

fun networkSummary(network: BitcoinNetwork) = when (network) {
    BitcoinNetwork.Mainnet -> "Mainnet: real Bitcoin, once the app is finished"
    BitcoinNetwork.Testnet -> "Testnet: practice coins with no value"
}

@Composable
fun BitcoinNetworkChoice(ui: Ui) = Section("Bitcoin network") {
    DividedRows(BitcoinNetwork.entries) {
        ChoiceRow(it.title, networkSummary(it).substringAfter(": ").replaceFirstChar(Char::uppercase), ui.state.network.bitcoin == it) {
            ui.act(DemoAction.SetBitcoinNetwork(it))
        }
    }
    RowDivider()
    DetailRow("Kept apart", "Each network has its own accounts and totals. A shared account stays on the network it was created for.")
}

@Composable
fun BackendChoice(ui: Ui) {
    AppCard {
        DividedRows(Backend.entries) {
            ChoiceRow(it.title, it.detail, ui.state.network.backend == it) { ui.act(DemoAction.SetBackend(it)) }
        }
    }
    StatusBanner(
        "What a Dojo can see",
        "Whoever runs it can link your accounts' addresses to each other, even over Tor. Running your own avoids that.",
        Tone.Info,
    )
    if (ui.state.network.backend == Backend.PersonalDojo) {
        AppTextField(
            "sample.onion", {}, "Dojo address", enabled = false, technical = true,
            support = "Pairing by QR code or address is turned off in the demo",
        )
    }
}
