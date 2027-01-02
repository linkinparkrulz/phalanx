package app.phalanx.phone

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.collaboration.SessionId
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.DetailRow
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.dojo.Pairing

@Composable
fun ColumnScope.DojoPage(screen: Screen, actions: Actions) {
    BodyText(
        "A Dojo is a Bitcoin server. It finds your wallets' coins, sends payments, and passes on messages through its Soroban, always " +
            "over Tor. Its owner sees which addresses belong together. Each person can use another one, and you can change it later.",
    )
    if (screen.isConnecting) {
        LoadingState(screen.waiting("Connecting. This can take two minutes"))
        return
    }
    if (screen.isSearching) {
        LoadingState(screen.waiting("Asking testnet Dojos. This can take two minutes"))
    } else {
        PrimaryButton("Find testnet Dojos", actions.findServers)
    }
    if (screen.servers.isNotEmpty()) {
        Section("From Dojo Bay") {
            for (server in screen.servers.sortedByDescending { it.findsCoins }) {
                val text = when {
                    server.findsCoins && server.relay != null -> "Finds coins and passes on messages"
                    server.findsCoins -> "Finds coins. Another Dojo's Soroban will pass on messages"
                    server.relay != null -> "Passes on messages, but can't find coins right now"
                    else -> null
                }
                if (text == null) DetailRow(server.name, "Not working now") else NavigationRow(server.name, text, icon = AppIcons.Coins) { actions.useDojo(server.dojo) }
            }
        }
        if (!screen.isSearching && screen.servers.none { it.findsCoins }) {
            BodyText("None of these can find coins right now. That can change within minutes. You can still make a wallet, and change the Dojo later.")
        }
    }
    ScanButton("Scan my own Dojo's pairing code", "This code isn't a Dojo's pairing details", { it.takeIf { Pairing.read(it) is Pairing.Valid } }, actions.useDojo)
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(
        text, { text = it }, "Or paste your own Dojo's pairing details", technical = true, singleLine = false,
        support = "In its maintenance tool, open Pairing. It shows a code to scan and a text to copy. If it shares no Soroban, one from Dojo Bay is used.",
    )
    SecondaryButton("Use this Dojo", { actions.useDojo(text) }, enabled = text.isNotBlank())
}

@Composable
fun ColumnScope.RelayPage(wallet: SessionId?, screen: Screen, actions: Actions) {
    BodyText(
        "A Soroban passes on encrypted messages. It can't read them, but it sees payment codes on invitations and when " +
            "messages arrive, and it can lose or delete them.",
    )
    if (wallet != null) {
        StatusBanner("Everyone has to change it", "This wallet's messages only arrive once everyone in it has chosen the same Soroban here. Do it only if the old one is gone.", Tone.Warning)
    } else {
        BodyText("Your Dojo's own is used if it shares one. Another one here is for your card and new wallets. Wallets you already have stay on theirs.")
    }
    if (screen.isSearching) {
        LoadingState(screen.waiting("Asking testnet Dojos. This can take two minutes"))
    } else {
        PrimaryButton("Find testnet Sorobans", actions.findServers)
    }
    val relays = screen.servers.filter { it.relay != null }
    if (relays.isNotEmpty()) {
        Section("From Dojo Bay") {
            for (server in relays) NavigationRow(server.name, relayLabel(server.relay!!), icon = AppIcons.Network) { server.relay?.let(actions.useRelay) }
        }
    }
    val mine = screen.me?.relay
    if (wallet != null && mine != null) SecondaryButton("Use the one on my card, ${relayLabel(mine)}", { actions.useRelay(mine) })
    ScanButton("Scan it from someone's card", "This code has no Soroban in it", ::scannedRelay, actions.useRelay)
    var text by rememberSaveable { mutableStateOf("") }
    AppTextField(text, { text = it }, "Or paste an onion address", technical = true, singleLine = false)
    SecondaryButton("Use this Soroban", { actions.useRelay(text) }, enabled = text.isNotBlank())
}

/** Only when something is wrong. */
@Composable
fun ListeningBanner(screen: Screen, actions: Actions) {
    if (!screen.isListening) {
        StatusBanner("Messages are off", "Nothing is sent or received until you turn them on.", Tone.Warning, action = "Turn on", onAction = { actions.listen(true) })
    } else if (screen.listeningProblem != null) {
        StatusBanner("Messages don't get through", "${screen.listeningProblem} Trying again.", Tone.Warning)
    }
}
