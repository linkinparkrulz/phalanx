package app.phalanx.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import app.phalanx.Route
import app.phalanx.designsystem.AppCard
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.ChoiceRow
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.DividedRows
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.RowDivider
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.ServiceRow
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.copyText
import app.phalanx.model.DemoAction
import app.phalanx.model.Denomination
import app.phalanx.model.NetworkState
import app.phalanx.model.Scenario
import kotlinx.coroutines.delay

private enum class NetworkTest(val progress: String) {
    Connection("Testing the connection"),
    RestartTor("Restarting Tor"),
}

@Composable
fun NetworkScreen(ui: Ui) = TopScreen(ui, "Network") {
    val context = LocalContext.current
    val network = ui.state.network
    var running by remember { mutableStateOf<NetworkTest?>(null) }
    var finished by remember { mutableStateOf<NetworkTest?>(null) }
    running?.let { test ->
        LaunchedEffect(test) {
            delay(1_200)
            ui.act(DemoAction.Refresh)
            finished = test
            running = null
        }
    }

    BitcoinNetworkChoice(ui)
    val state = if (network.isOnline) "Connected" else "Not connected"
    BodyText("The demo never connects to anything. These are sample readings.")
    Section("Connections") {
        ServiceRow("Tor", state, network.isOnline)
        RowDivider()
        ServiceRow(network.backend.title, state, network.isOnline)
        RowDivider()
        ServiceRow("Soroban messages", state, network.isOnline)
        RowDivider()
        ServiceRow("PayNym directory", state, network.isOnline)
        RowDivider()
        DetailRow("Block height", network.blockHeight.toString(), technical = true)
        RowDivider()
        DetailRow("Last sync", ago(network.lastSync, ui.now))
    }
    running?.let { AppCard { LoadingState(it.progress) } }
    if (running == null && finished != null) {
        if (network.isOnline) {
            StatusBanner("Everything answered", "Tor, the Dojo and Soroban are reachable (simulated).", Tone.Success)
        } else {
            StatusBanner("No connection", "Tor couldn't start a circuit (simulated). Check your internet connection.", Tone.Error)
        }
    }
    PrimaryButton("Test connection", { running = NetworkTest.Connection }, enabled = running == null)
    SecondaryButton("Restart Tor", { running = NetworkTest.RestartTor }, enabled = running == null)
    Section("Demo controls") {
        ToggleRow("Pretend to be offline", "See how each screen behaves without a connection", !network.isOnline) {
            finished = null
            ui.act(DemoAction.SetOnline(!it))
        }
    }
    BackendChoice(ui)
    SecondaryButton("Copy diagnostics", { copyText(context, "Diagnostics", diagnostics(network)) }, icon = AppIcons.Copy)
    BodyText("Diagnostics leave out addresses, names, balances and credentials.")
}

private fun diagnostics(network: NetworkState) = """
    Yumitori demo
    Bitcoin network: ${network.bitcoin.title}
    Backend type: ${network.backend.title}
    Connected: ${network.isOnline}
    Block height: ${network.blockHeight}
""".trimIndent()

@Composable
fun SettingsScreen(ui: Ui) = TopScreen(ui, "Settings") {
    val settings = ui.state.settings
    Section("Privacy") {
        ToggleRow("Hide balances", "Hides every amount, including from screen readers", settings.hideBalances) {
            ui.act(DemoAction.ToggleBalances)
        }
        RowDivider()
        ToggleRow("Block screenshots", "Backup screens are always blocked", settings.blockScreenshots) {
            ui.act(DemoAction.SetBlockScreenshots(it))
        }
    }
    Section("Amounts") {
        ChoiceRow("BTC", "Eight decimals, like 0.12840000", settings.denomination == Denomination.Btc) {
            ui.act(DemoAction.SetDenomination(Denomination.Btc))
        }
        RowDivider()
        ChoiceRow("Sats", "Whole satoshis, like 12,840,000", settings.denomination == Denomination.Sats) {
            ui.act(DemoAction.SetDenomination(Denomination.Sats))
        }
    }
    Section("Security") {
        ToggleRow("App lock", "The demo doesn't lock yet", settings.appLock) {
            ui.act(DemoAction.SetAppLock(it))
        }
    }
    Section("Recovery") {
        NavigationRow("Backup", backupSummary(ui.state, ui.now), AppIcons.Shield) { ui.go(Route.Backup) }
        RowDivider()
        if (ui.state.hasPersonalWallet) {
            NavigationRow("Recovery words", "For your personal wallet only", AppIcons.Document) { ui.go(Route.RecoveryWords(isOnboarding = false)) }
            RowDivider()
        }
        NavigationRow("Practise rolling a passphrase", "With five real dice", AppIcons.Dice) { ui.go(Route.Passphrase(isOnboarding = false)) }
    }
    Section("About") {
        NavigationRow("Network", "${ui.state.network.bitcoin.title}, ${ui.state.network.backend.title}", AppIcons.Network) { ui.go(Route.Network) }
        RowDivider()
        NavigationRow("Demo data", "Switch to another situation or start over", AppIcons.Settings) { ui.go(Route.DemoScenarios) }
        RowDivider()
        NavigationRow("Licenses", "Fonts, libraries and word list", AppIcons.Document) { ui.go(Route.Licenses) }
    }
}

@Composable
fun ScenariosScreen(ui: Ui) = DetailScreen(ui, "Demo data") {
    BodyText("Each choice replaces everything in the demo. Your settings stay.")
    AppCard {
        DividedRows(Scenario.entries) { scenario ->
            NavigationRow(scenario.title, scenario.detail) {
                ui.act(DemoAction.LoadScenario(scenario))
                ui.restart(if (scenario == Scenario.Start) Route.Welcome else Route.Wallets)
            }
        }
    }
}

@Composable
fun LicensesScreen(ui: Ui) = DetailScreen(ui, "Licenses") {
    val resources = LocalResources.current
    BodyText("Kotlin, Jetpack Compose and the AndroidX libraries are used under the Apache License 2.0.")
    listOf(
        "Inter" to app.phalanx.designsystem.R.raw.license_inter,
        "IBM Plex Mono" to app.phalanx.designsystem.R.raw.license_plex_mono,
    ).forEach { (name, id) ->
        val text = remember(id) { resources.openRawResource(id).bufferedReader().use { it.readText() } }
        Section(name) { DetailRow("SIL Open Font License 1.1", text) }
    }
    Section("EFF Long Wordlist") {
        DetailRow(
            "CC BY 3.0 US",
            "\"EFF Long Wordlist\" by the Electronic Frontier Foundation, eff.org/dice, used unchanged under " +
                "creativecommons.org/licenses/by/3.0/us",
        )
    }
    Text("Yumitori itself is free software under the GNU General Public License, version 3, without any warranty.", style = AppType.secondary, color = AppColors.TextSecondary)
}
