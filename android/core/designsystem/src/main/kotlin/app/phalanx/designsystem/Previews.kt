package app.phalanx.designsystem

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.Denomination
import app.phalanx.model.DemoText
import app.phalanx.model.Sats

// The galleries are public so the screenshot tests render exactly what the previews show.

private const val LONG_NAME = "Erin Featherstonehaugh-Montgomery and Partners"

@Preview(name = "Default", widthDp = 360)
@Preview(name = "Large type", widthDp = 360, fontScale = 2f)
@Preview(name = "Small screen", widthDp = 280)
annotation class ComponentPreviews

@Composable
private fun Gallery(amounts: AmountDisplay = AmountDisplay(), content: @Composable ColumnScope.() -> Unit) =
    PhalanxTheme(amounts) {
        Surface(color = AppColors.Grey) {
            Column(
                Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }

private val people = List(24) { DemoText.paymentCode("person-$it") }

@ComponentPreviews
@Composable
fun WalletGallery() = Gallery { Wallets() }

@Preview(name = "Balances hidden", widthDp = 360)
@Composable
fun HiddenWalletGallery() = Gallery(AmountDisplay(isHidden = true)) { Wallets() }

@Preview(name = "Sats", widthDp = 360)
@Composable
fun SatsWalletGallery() = Gallery(AmountDisplay(denomination = Denomination.Sats)) { Wallets() }

@Preview(name = "Testnet", widthDp = 360)
@Composable
fun TestnetWalletGallery() = Gallery(AmountDisplay(network = BitcoinNetwork.Testnet)) { Wallets() }

@Composable
private fun Wallets() {
    BalanceHeader("Personal balance", Sats(1_800_000), Sats(750_000))
    AppCard {
        WalletCard("Deposit", Sats(1_450_000), Sats.Zero, "Native SegWit", emptyList(), "Up to date", Tone.Success, {})
        RowDivider()
        WalletCard("Family Vault", Sats(35_000_000), Sats.Zero, "2-of-3", people.take(3), "Up to date", Tone.Success, {})
        RowDivider()
        WalletCard(LONG_NAME, Sats.Max, Sats(750_000), "3-of-5", people.take(5), "1 proposal needs you", Tone.Warning, {})
    }
    AppCard {
        TransactionRow("Monthly savings", Sats(5_290_000), "14:17", "865 confirmations", Tone.Success) {}
        RowDivider()
        TransactionRow(LONG_NAME, Sats(-850_000), "14:17", "Waiting for a block", Tone.Warning) {}
        RowDivider()
        UtxoRow("Tax refund", Sats(2_400_000), DemoText.address("a"), "Confirmed", Tone.Success, true, {})
        RowDivider()
        UtxoRow("Held", Sats(2_400_000), DemoText.address("b"), "Held by a proposal", Tone.Warning, false, {}, false)
        RowDivider()
        ProposalCard("Roof repair", "Bob", people[1], Sats(2_500_924), "Needs your review", Tone.Warning) {}
    }
}

@ComponentPreviews
@Composable
fun PeopleGallery() = Gallery {
    AppCard {
        ParticipantRow("You", people[0], null, "Ready", Tone.Success)
        RowDivider()
        ParticipantRow("Bob", people[1], "Started this proposal", "Offline", Tone.Warning)
        RowDivider()
        ParticipantRow("Charlie", people[2], null, "Declined", Tone.Error)
        RowDivider()
        PayNymRow(LONG_NAME, people[3], isVerified = false, relation = "You follow each other") {}
    }
    DetailRow("Address") { BitcoinAddress(DemoText.address("preview")) }
    QrCodeView("preview")
}

@Preview(name = "Pepehashes", widthDp = 360)
@Composable
fun PepehashGallery() = Gallery {
    people.chunked(4).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { row.forEach { Pepehash(it, 76.dp) } }
    }
    PepehashGroup(people.take(5), 40.dp)
}

@ComponentPreviews
@Composable
fun ControlGallery() = Gallery {
    PrimaryButton("Create proposal", {})
    PrimaryButton("Create proposal", {}, enabled = false)
    SecondaryButton("Inspect transaction", {}, icon = AppIcons.Document)
    DestructiveButton("Reject", {})
    AppTextField("0.02500000", {}, "Amount", unit = "BTC", technical = true, support = "Available: 0.12840000 BTC")
    AppTextField("not an address", {}, "Recipient", error = "The demo accepts only its sample recipients")
    SecureTextField(rememberTextFieldState("passphrase"), "Passphrase")
    AppCard {
        ToggleRow("Hide balances", "Covers screen readers too", true, {})
        RowDivider()
        ChoiceRow("2-of-3", "Any two of three people approve", true, {})
        RowDivider()
        CheckRow("Alice", "Identity verified", false, {})
    }
}

@ComponentPreviews
@Composable
fun StateGallery() = Gallery {
    StatusBanner("You're offline", "Balances may be out of date.", Tone.Warning, action = "Open network", onAction = {})
    StatusBanner("Couldn't reach the Dojo", "Check the address and try again.", Tone.Error)
    LoadingState("Testing the connection")
    EmptyState(AppIcons.Wallet, "No wallets yet", "Create one with people you trust, or join theirs.")
}
