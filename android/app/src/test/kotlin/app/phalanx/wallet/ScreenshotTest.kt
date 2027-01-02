package app.phalanx.wallet

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import app.phalanx.phone.Actions
import app.phalanx.phone.Page
import app.phalanx.phone.Screen
import app.phalanx.wallet.Samples.on
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.util.Locale
import java.util.TimeZone

/** A page to take a picture of, after a tap on [tap]. */
class Shot(private val name: String, val height: Int, val page: Page, val screen: Screen = Samples.screen, val settings: Settings = Settings(), val tap: String? = null, val fontScale: Float = 1f, val isLocked: Boolean = false) {
    override fun toString() = name
}

/** Writes the review pictures in android/app/screenshots when run with recordRoborazziDebug. */
@RunWith(ParameterizedRobolectricTestRunner::class)
class ScreenshotTest(private val shot: Shot) {
    @get:Rule val compose = createComposeRule()

    @Test fun capture() {
        Locale.setDefault(Locale.UK)
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        RuntimeEnvironment.setQualifiers("w${if (shot.fontScale > 1) 320 else 390}dp-h${shot.height}dp-xhdpi")
        RuntimeEnvironment.setFontScale(shot.fontScale)
        val dice = Dice().apply {
            model.begin()
            listOf("31425", "26134", "54213").forEach { roll ->
                roll.forEach { model.enter(it.digitToInt()) }
                if (roll != "54213") model.addWord()
            }
        }
        val lock = Samples.lock()
        compose.setContent { if (shot.isLocked) LockScreen(lock) else PhalanxApp(shot.screen.on(shot.page), Actions(), shot.settings, {}, dice, lock) }
        shot.tap?.let { compose.onAllNodesWithText(it).onLast().performClick() }
        compose.onRoot().captureRoboImage("screenshots/$shot.png")
    }

    companion object {
        private val family = Samples.family.id
        private val new = Samples.connected.copy(payNyms = emptyMap())

        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun shots() = listOf(
            Shot("01-welcome", 844, Page.Name, Screen()),
            Shot("02-start-new", 844, MainPage.Start, Screen()),
            Shot("03-connect-to-a-dojo", 844, Page.Dojo, Screen(me = Samples.me.copy(relay = null), servers = Samples.servers)),
            Shot("04-accounts-empty", 844, Page.Home, new),
            Shot("05-accounts", 1000, Page.Home),
            Shot("06-accounts-hidden", 1000, Page.Home, settings = Settings(hideBalances = true)),
            Shot("07-create-wallet", 844, Page.NewWallet, new),
            Shot("08-invitation", 844, Page.Session(Samples.invitation.id)),
            Shot("09-compare-the-code", 1000, Page.Session(Samples.setup.id)),
            Shot("10-wallet", 1200, Page.Session(family)),
            Shot("11-wallet-coins", 844, Page.Session(family), tap = "Coins"),
            Shot("12-wallet-manage", 844, Page.Session(family), tap = "Manage"),
            Shot("13-wallet-needs-backup", 844, Page.Session(family), Samples.screen.copy(saved = emptyMap())),
            Shot("14-receive", 900, MainPage.Receive(family)),
            Shot("15-send", 1000, Page.NewPayment(family)),
            Shot("16-review", 900, Page.Review(family, Samples.offer)),
            Shot("17-payment-to-approve", 1300, Page.Payment(family, Samples.asked.proposal.id)),
            Shot("18-transaction", 844, MainPage.Transaction(family, "d".repeat(64))),
            Shot("32-transaction-on-its-way", 844, MainPage.Transaction(family, Samples.sending.txid), Samples.sent),
            Shot("33-transaction-received", 844, MainPage.Transaction(family, "e".repeat(64))),
            Shot("34-payment-three-approvals", 844, Page.Payment(Samples.club.id, "77"), Samples.sent),
            Shot("35-payment-sent", 844, Page.Payment(family, "88"), Samples.sent),
            Shot("19-participants", 844, MainPage.Participants(family)),
            Shot("20-details", 1000, MainPage.Details(family)),
            Shot("21-activity", 1000, MainPage.Activity),
            Shot("22-paynyms", 844, MainPage.PayNyms),
            Shot("23-my-paynym", 1200, Page.PayNym),
            Shot("24-person", 1000, Page.Person(Samples.bob)),
            Shot("25-network", 844, MainPage.Network),
            Shot("26-settings", 844, MainPage.Settings),
            Shot("27-backup", 1000, Page.Backup, Samples.screen.copy(hasBackupPassword = false)),
            Shot("28-dice", 844, MainPage.Dice),
            Shot("40-locked", 844, Page.Home, isLocked = true),
            Shot("36-app-lock", 844, MainPage.Lock),
            Shot("37-choose-a-pin", 844, MainPage.Lock, tap = "Set a PIN"),
            Shot("38-my-card", 1300, Page.MyCard),
            Shot("39-add-a-person", 844, Page.AddPerson),
            Shot("30-accounts-large-type", 1700, Page.Home, fontScale = 2f),
            Shot("31-payment-large-type", 3000, Page.Payment(family, Samples.asked.proposal.id), fontScale = 2f),
        )
    }
}
