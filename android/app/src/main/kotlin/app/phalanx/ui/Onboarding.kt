package app.phalanx.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.CheckRow
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.R as DesignR
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.SecureTextField
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.model.Backend
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.DemoAction
import app.phalanx.model.Scenario

@Composable
fun WelcomeScreen(ui: Ui) = AppScaffold(
    "Phalanx",
    navigation = null,
    actions = { IconAction(AppIcons.Network, "Network settings", { ui.go(Route.OnboardingNetwork) }) },
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(DesignR.drawable.logo), contentDescription = null, Modifier.size(96.dp))
        Text(
            "Hold Bitcoin together",
            Modifier.padding(top = 16.dp, bottom = 8.dp),
            style = AppType.mainBalance,
            color = AppColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            "Share a wallet with people you trust. Spending takes several of you, and no company holds the keys.",
            style = AppType.body,
            color = AppColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
    PrimaryButton("Create identity", { ui.go(Route.CreateIdentity) })
    SecondaryButton("Explore with sample wallets", {
        ui.act(DemoAction.LoadScenario(Scenario.Standard))
        ui.restart(Route.Wallets)
    })
    Section("Coming back?") {
        NavigationRow("Restore identity", "Your PayNym and contacts", AppIcons.Person) { ui.go(Route.RestoreIdentity) }
        RowDivider()
        NavigationRow("Restore a wallet share", "Your part of a shared wallet", AppIcons.Shield) { ui.go(Route.RestoreShare) }
        RowDivider()
        NavigationRow("Network", "${ui.state.network.bitcoin.title}, ${ui.state.network.backend.title}", AppIcons.Network) { ui.go(Route.OnboardingNetwork) }
    }
}

@Composable
fun CreateIdentityScreen(ui: Ui) = DetailScreen(ui, "Create identity") {
    var name by rememberSaveable { mutableStateOf("") }
    BodyText("Your identity lets others invite you and check that it's really you. It holds no Bitcoin.")
    AppTextField(name, { name = it.take(40) }, "Your name", support = "Shown to people you share a wallet with")
    LockSwitch(ui)
    PrimaryButton("Continue", {
        ui.act(DemoAction.CreateIdentity(name))
        ui.replace(Route.IdentityBackup(isOnboarding = true))
    }, enabled = name.isNotBlank())
}

@Composable
fun LockSwitch(ui: Ui) = AppCard {
    ToggleRow(
        "App lock",
        "Ask for your fingerprint or PIN. The demo doesn't lock yet.",
        ui.state.settings.appLock,
    ) { ui.act(DemoAction.SetAppLock(it)) }
}

@Composable
fun IdentityBackupScreen(ui: Ui, isOnboarding: Boolean) = DetailScreen(ui, "Identity backup") {
    var hasWritten by rememberSaveable { mutableStateOf(false) }
    var knowsLimit by rememberSaveable { mutableStateOf(false) }
    BodyText("A finished app shows 12 recovery words here. The demo shows placeholders, because it has no real key.")
    AppCard {
        Text(
            (1..12).chunked(2).joinToString("\n") { row -> row.joinToString("   ") { "${it.toString().padStart(2)}. sample" } },
            Modifier.padding(16.dp), style = AppType.amount, color = AppColors.TextPrimary,
        )
    }
    StatusBanner(
        "This doesn't back up your wallets",
        "These words restore your identity and contacts. Each shared wallet has its own backup.",
        Tone.Warning,
    )
    AppCard {
        CheckRow("I wrote the words down", "On paper, kept somewhere safe", hasWritten, { hasWritten = it })
        RowDivider()
        CheckRow("I know wallets need their own backup", "I'll make one when I join a wallet", knowsLimit, { knowsLimit = it })
    }
    PrimaryButton("Backup is done", {
        ui.act(DemoAction.VerifyIdentityBackup)
        if (isOnboarding) ui.replace(Route.Passphrase(isOnboarding = true)) else ui.back()
    }, enabled = hasWritten && knowsLimit)
}

@Composable
fun RestoreIdentityScreen(ui: Ui) = DetailScreen(ui, "Restore identity") {
    BodyText("Brings back your PayNym, name and contacts. It doesn't bring back wallet shares.")
    NeverTypeRealWords()
    SecureTextField(rememberTextFieldState(), "Recovery words", enabled = false, support = "Typing is turned off in the demo")
    PrimaryButton("Restore the sample identity", {
        ui.act(DemoAction.LoadScenario(Scenario.Empty))
        ui.restart(Route.Wallets)
    })
}

@Composable
fun RestoreShareScreen(ui: Ui) = DetailScreen(ui, "Restore a wallet share") {
    BodyText("Brings back your part of a shared wallet from its encrypted backup file and passphrase. One share can't spend alone.")
    NeverTypeRealWords()
    SecureTextField(rememberTextFieldState(), "Backup passphrase", enabled = false, support = "Typing is turned off in the demo")
    PrimaryButton("Restore the sample wallets", {
        ui.act(DemoAction.LoadScenario(Scenario.Standard))
        ui.restart(Route.Wallets)
    })
    StatusBanner(
        "Unfinished signatures don't come back",
        "After a restore, any proposal that was part way through signing has to start again.",
        Tone.Info,
    )
}

@Composable
private fun NeverTypeRealWords() = StatusBanner(
    "Don't use real recovery words here", "This is a demo and can't protect them.", Tone.Error,
)

@Composable
fun OnboardingNetworkScreen(ui: Ui) = DetailScreen(ui, "Network") {
    BitcoinNetworkChoice(ui)
    BodyText("A Dojo is the server that reads the blockchain for you. All traffic to it goes through Tor.")
    BackendChoice(ui)
    BodyText("You can switch at any time. The app never changes server on its own.")
    if (ui.state.identity != null) {
        PrimaryButton("Finish", { ui.restart(Route.Wallets) })
    } else {
        PrimaryButton("Save", ui.back)
    }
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
    DetailRow("Kept apart", "Each network has its own wallets and total. A wallet stays on the network it was created for.")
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
        "Whoever runs it can link your wallets' addresses to each other, even over Tor. Running your own avoids that.",
        Tone.Info,
    )
    if (ui.state.network.backend == Backend.PersonalDojo) {
        AppTextField(
            "sample.onion", {}, "Dojo address", enabled = false, technical = true,
            support = "Pairing by QR code or address is turned off in the demo",
        )
    }
}
