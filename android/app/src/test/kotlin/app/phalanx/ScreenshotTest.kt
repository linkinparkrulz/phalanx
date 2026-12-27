package app.phalanx

import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import app.phalanx.designsystem.AmountDisplay
import app.phalanx.designsystem.ControlGallery
import app.phalanx.designsystem.HiddenWalletGallery
import app.phalanx.designsystem.PeopleGallery
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.designsystem.SatsWalletGallery
import app.phalanx.designsystem.StateGallery
import app.phalanx.designsystem.WalletGallery
import app.phalanx.model.DemoAction
import app.phalanx.model.DemoState
import app.phalanx.model.SampleData
import app.phalanx.model.Scenario
import app.phalanx.model.Threshold
import app.phalanx.ui.Screen
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import java.util.TimeZone

private const val PHONE = "w390dp-h844dp-xhdpi"
private const val TALL = "w390dp-h1900dp-xhdpi"
private const val SMALL = "w320dp-h2600dp-xhdpi"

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

/** Writes the review pictures in android/screenshots when run with recordRoborazziDebug. */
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
            val settings = shot.state.settings
            PhalanxTheme(AmountDisplay(settings.hideBalances, settings.denomination)) {
                if (shot.route != null) Screen(testUi(shot.state), shot.route) else shot.content?.invoke()
            }
        }
        compose.onRoot().captureRoboImage("../screenshots/${shot.name}.png")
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
            val transaction = sample().wallet(FAMILY)!!.transactions[1]
            val proposal = Route.ProposalReview(SampleData.FAMILY_PROPOSAL)
            return listOf(
                Shot("01-welcome", route = Route.Welcome, state = sample(Scenario.Start)),
                Shot("02-wallets", route = Route.Wallets),
                Shot("03-wallet", TALL, route = Route.WalletDetail(FAMILY)),
                Shot("04-transaction", TALL, route = Route.TransactionDetail(FAMILY, transaction.id)),
                Shot("05-receive", TALL, route = Route.Receive(FAMILY)),
                Shot("06-send", TALL, route = Route.Send(FAMILY)),
                Shot("07-coins", route = Route.CoinControl(FAMILY)),
                Shot("08-proposal", TALL, route = proposal),
                Shot("09-inspect-transaction", TALL, route = Route.ProposalTransaction(SampleData.FAMILY_PROPOSAL)),
                Shot("10-wallet-setup", route = Route.WalletSetup("wallet-1"), state = setup),
                Shot("11-activity", TALL, route = Route.Activity, state = busy),
                Shot("12-paynyms", route = Route.PayNyms),
                Shot("13-contact", TALL, route = Route.ContactDetail("erin")),
                Shot("14-network", TALL, route = Route.Network),
                Shot("15-settings", TALL, route = Route.Settings),
                Shot("16-identity-backup", route = Route.IdentityBackup(isOnboarding = true)),
                Shot("20-wallets-hidden", route = Route.Wallets, state = hidden),
                Shot("21-proposal-hidden", TALL, route = proposal, state = hidden),
                Shot("22-wallets-offline", route = Route.Wallets, state = offline),
                Shot("23-wallets-empty", route = Route.Wallets, state = sample(Scenario.Empty)),
                Shot("24-wallets-many-requests", route = Route.Wallets, state = busy),
                Shot("30-wallets-large-type", SMALL, 2f, route = Route.Wallets),
                Shot("31-wallet-large-type", "w320dp-h3600dp-xhdpi", 2f, route = Route.WalletDetail(FAMILY)),
                Shot("32-proposal-large-type", "w320dp-h5200dp-xhdpi", 2f, route = proposal),
                Shot("33-send-large-type", "w320dp-h3600dp-xhdpi", 2f, route = Route.Send(FAMILY)),
                Shot("40-components-wallets", TALL) { WalletGallery() },
                Shot("41-components-hidden", TALL) { HiddenWalletGallery() },
                Shot("42-components-sats", TALL) { SatsWalletGallery() },
                Shot("43-components-people", TALL) { PeopleGallery() },
                Shot("44-components-controls", TALL) { ControlGallery() },
                Shot("45-components-states") { StateGallery() },
                Shot("46-components-wallets-large-type", SMALL, 2f) { WalletGallery() },
                Shot("47-components-controls-large-type", SMALL, 2f) { ControlGallery() },
            )
        }
    }
}
