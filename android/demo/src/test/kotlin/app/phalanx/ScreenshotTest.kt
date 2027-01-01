package app.phalanx

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.phalanx.designsystem.ControlGallery
import app.phalanx.designsystem.HiddenWalletGallery
import app.phalanx.designsystem.PeopleGallery
import app.phalanx.designsystem.PepehashGallery
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.designsystem.SatsWalletGallery
import app.phalanx.designsystem.StateGallery
import app.phalanx.designsystem.WalletGallery
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.DemoAction
import app.phalanx.model.DemoState
import app.phalanx.model.SampleData
import app.phalanx.model.Scenario
import app.phalanx.model.SetupPath
import app.phalanx.model.Threshold
import app.phalanx.designsystem.PassphraseModel
import app.phalanx.ui.PassphraseScreen
import app.phalanx.ui.Screen
import app.phalanx.ui.amountDisplay
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import java.util.TimeZone

private const val PHONE = "w390dp-h844dp-xhdpi"
private const val GALLERY = "w390dp-h1900dp-xhdpi"

/** Tall enough to show the whole screen without scrolling. */
private fun phone(height: Int) = "w390dp-h${height}dp-xhdpi"
private fun small(height: Int) = "w320dp-h${height}dp-xhdpi"

class Shot(
    val name: String,
    val size: String = PHONE,
    val fontScale: Float = 1f,
    val state: DemoState = sample(),
    val route: Route? = null,
    val content: (@Composable () -> Unit)? = null,
) {
    override fun toString() = name
}

/** The launcher icon as a round mask shows it: the middle 72 dp of a 108 dp canvas. */
@Composable
private fun AppIcon() = Box(
    Modifier.size(72.dp).clip(CircleShape).background(colorResource(R.color.logo_blue)),
    contentAlignment = Alignment.Center,
) {
    Image(painterResource(app.phalanx.designsystem.R.drawable.ic_launcher_foreground), contentDescription = null, Modifier.requiredSize(108.dp))
}

private fun passphrase(name: String, model: PassphraseModel, size: String = PHONE, fontScale: Float = 1f) =
    Shot(name, size, fontScale) { PassphraseScreen(testUi(sample()), isOnboarding = true, model) }

/** The example from Ashigaru Desktop's own pictures. */
private fun rolled(words: Int, unfinished: String = "") = PassphraseModel().apply {
    begin()
    listOf("31425", "26134", "54213", "12645", "43561", "65324").take(words).forEach {
        it.forEach { die -> enter(die.digitToInt()) }
        addWord()
    }
    unfinished.forEach { enter(it.digitToInt()) }
}

/** Writes the review pictures in android/demo/screenshots when run with recordRoborazziDebug. */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenshotTest(private val shot: Shot) {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun capture() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        RuntimeEnvironment.setQualifiers(shot.size)
        RuntimeEnvironment.setFontScale(shot.fontScale)
        compose.setContent {
            PhalanxTheme(amountDisplay(shot.state)) {
                if (shot.route != null) Screen(testUi(shot.state), shot.route) else shot.content?.invoke()
            }
        }
        compose.onRoot().captureRoboImage("screenshots/${shot.name}.png")
    }

    companion object {
        private const val FAMILY = SampleData.FAMILY

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots(): List<Shot> {
            val hidden = sample(Scenario.Standard, DemoAction.ToggleBalances)
            val busy = sample(Scenario.Busy)
            val offline = sample(Scenario.Offline)
            val setup = sample(
                Scenario.Standard, DemoAction.CreateWallet("Trip Fund", Threshold(2, 3), listOf("alice", "bob")),
                DemoAction.AdvanceSetup("wallet-1"),
            )
            val unsaved = sample(
                Scenario.Standard, DemoAction.CreateWallet("Trip Fund", Threshold(2, 2), listOf("alice")),
                DemoAction.AdvanceSetup("wallet-1"), DemoAction.AdvanceSetup("wallet-1"),
            )
            val start = sample(Scenario.Start)
            val restored = sample(Scenario.Start, DemoAction.FinishSetup(SetupPath.Ashigaru))
            val shareOnly = sample(Scenario.Start, DemoAction.FinishSetup(SetupPath.Share))
            val transaction = sample().wallet(FAMILY)!!.transactions[1]
            val proposal = Route.ProposalReview(SampleData.FAMILY_PROPOSAL)
            val testnet = sample(Scenario.Standard, DemoAction.SetBitcoinNetwork(BitcoinNetwork.Testnet))
            return listOf(
                Shot("01-welcome", route = Route.Welcome, state = start),
                Shot("02-accounts", phone(1000), route = Route.Wallets),
                Shot("03-wallet", phone(980), route = Route.WalletDetail(FAMILY)),
                Shot("04-transaction", phone(1290), route = Route.TransactionDetail(FAMILY, transaction.id)),
                Shot("05-receive", phone(1110), route = Route.Receive(FAMILY)),
                Shot("06-send", phone(1080), route = Route.Send(FAMILY)),
                Shot("07-coins", route = Route.WalletDetail(FAMILY, WalletTab.Coins)),
                Shot("08-proposal", phone(1740), route = proposal),
                Shot("09-inspect-transaction", phone(1010), route = Route.ProposalTransaction(SampleData.FAMILY_PROPOSAL)),
                Shot("17-create-wallet", route = Route.CreateWallet),
                Shot("10-wallet-setup", route = Route.WalletSetup("wallet-1"), state = setup),
                Shot("11-activity", phone(1090), route = Route.Activity, state = busy),
                Shot("18-invitation", phone(1200), route = Route.InvitationReview("invite-club"), state = busy),
                Shot("19-my-paynym", phone(1240), route = Route.MyPayNym),
                Shot("12-paynyms", route = Route.PayNyms),
                Shot("13-contact", phone(1000), route = Route.ContactDetail("erin")),
                Shot("14-network", phone(1480), route = Route.Network),
                Shot("15-settings", phone(1140), route = Route.Settings),
                Shot("16-recovery-words", route = Route.RecoveryWords(isOnboarding = true), state = start),
                Shot("50-restore-wallet", route = Route.RestoreWallet, state = start),
                Shot("51-restore-words", phone(1050), route = Route.EnterRecovery(SetupPath.Words), state = start),
                Shot("52-restore-file", route = Route.EnterRecovery(SetupPath.Ashigaru), state = start),
                Shot("53-restore-summary", phone(900), route = Route.RestoreSummary(SetupPath.Ashigaru), state = start),
                Shot("54-accounts-found", phone(1150), route = Route.AccountsFound(SetupPath.Ashigaru), state = restored),
                Shot("55-participation", phone(900), route = Route.EnterRecovery(SetupPath.Share), state = start),
                Shot("56-participation-restored", route = Route.AccountsFound(SetupPath.Share), state = shareOnly),
                Shot("57-choose-dojo", phone(980), route = Route.ChooseDojo(SetupPath.Create), state = start),
                Shot("58-claim-paynym", route = Route.ClaimPayNym),
                Shot("60-accounts-restored", phone(1000), route = Route.Wallets, state = restored),
                Shot("61-accounts-shared-only", phone(1000), route = Route.Wallets, state = shareOnly),
                Shot("62-personal-account", phone(980), route = Route.WalletDetail(SampleData.DEPOSIT)),
                Shot("63-kept-account", route = Route.WalletDetail(SampleData.POSTMIX), state = restored),
                Shot("64-personal-receive", phone(1110), route = Route.Receive(SampleData.DEPOSIT)),
                Shot("65-personal-details", route = Route.WalletInfo(SampleData.DEPOSIT)),
                Shot("66-add-account", route = Route.AddAccount),
                Shot("67-backup", phone(1500), route = Route.Backup),
                Shot("68-backup-required", phone(1600), route = Route.Backup, state = unsaved),
                Shot("69-accounts-backup-required", phone(1000), route = Route.Wallets, state = unsaved),
                Shot("70-welcome-large-type", small(1150), 2f, route = Route.Welcome, state = start),
                Shot("71-backup-large-type", small(2900), 2f, route = Route.Backup),
                passphrase("27-passphrase", PassphraseModel()),
                passphrase("28-passphrase-word", rolled(2, unfinished = "54213")),
                passphrase("29-passphrase-review", rolled(6), phone(1030)),
                passphrase("34-passphrase-word-large-type", rolled(2, unfinished = "54213"), small(860), 2f),
                passphrase("35-passphrase-review-large-type", rolled(6), small(2480), 2f),
                Shot("20-accounts-hidden", phone(1000), route = Route.Wallets, state = hidden),
                Shot("21-proposal-hidden", phone(1740), route = proposal, state = hidden),
                Shot("22-accounts-offline", phone(1000), route = Route.Wallets, state = offline),
                Shot("23-accounts-empty", phone(1000), route = Route.Wallets, state = sample(Scenario.Empty)),
                Shot("24-accounts-many-requests", phone(1000), route = Route.Wallets, state = busy),
                Shot("25-accounts-testnet", phone(1000), route = Route.Wallets, state = testnet),
                Shot("26-proposal-testnet", phone(1740), route = Route.ProposalReview("proposal-practice"), state = testnet),
                Shot("30-accounts-large-type", small(2100), 2f, route = Route.Wallets),
                Shot("31-wallet-large-type", small(2320), 2f, route = Route.WalletDetail(FAMILY)),
                Shot("32-proposal-large-type", small(2920), 2f, route = proposal),
                Shot("33-send-large-type", small(2100), 2f, route = Route.Send(FAMILY)),
                Shot("40-components-wallets", GALLERY) { WalletGallery() },
                Shot("41-components-hidden", GALLERY) { HiddenWalletGallery() },
                Shot("42-components-sats", GALLERY) { SatsWalletGallery() },
                Shot("43-components-people", GALLERY) { PeopleGallery() },
                Shot("44-components-controls", GALLERY) { ControlGallery() },
                Shot("49-components-pepehashes") { PepehashGallery() },
                Shot("48-app-icon") { AppIcon() },
                Shot("45-components-states") { StateGallery() },
                Shot("46-components-wallets-large-type", small(2700), 2f) { WalletGallery() },
                Shot("47-components-controls-large-type", small(1900), 2f) { ControlGallery() },
            )
        }
    }
}
