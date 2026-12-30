package app.phalanx.dojotest

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.phalanx.designsystem.decodePicture
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Coin
import app.phalanx.dojo.DojoStatus
import app.phalanx.dojo.Listing
import app.phalanx.dojo.Listings
import app.phalanx.dojo.Problem
import app.phalanx.dojo.Reach
import app.phalanx.dojo.TorState
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1900dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val taps = mutableListOf<String>()
    private val actions = Actions(
        pairText = { taps += "pair $it" },
        pair = { taps += "pair ${it.label}" },
        openDojoBay = { taps += "dojo bay" },
        choose = { taps += "choose ${it.name}" },
        checkReach = { taps += "reach" },
        lookUp = { taps += "look up $it" },
        broadcast = { taps += "send $it" },
        cancel = { taps += "stop" },
        forget = { taps += "forget" },
    )
    private val address = "tb1psr54urp0a4zjg2temls9h9jca3prxnwaqtjdlsevfa9vc48fuvnsr0p45n"

    private fun connected(blockAgeMinutes: Long = 12) = Screen(
        dojo = samplePairing().label,
        status = DojoStatus("1.30.0", 118_204, System.currentTimeMillis() / 1000 - blockAgeMinutes * 60 - 5, null),
        soroban = SorobanCheck.Answers,
    )

    private fun show(name: String, screen: Screen) {
        compose.setContent {
            PhalanxTheme(notice = NOTICE) { TestApp(screen, actions) }
        }
        compose.onRoot().captureRoboImage("build/screens/$name.png")
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun type(field: String, text: String) = compose.onNode(hasSetTextAction() and hasText(field)).performScrollTo().performTextInput(text)

    @Test fun start() {
        show("start", Screen(problem = Problem.BadKey.text))
        tap("Choose from Dojo Bay")
        type("Pairing details", "abc")
        tap("Connect")
        assertEquals(listOf("dojo bay", "pair abc"), taps)
    }

    @Test fun connecting() {
        show("connecting", Screen(dojo = samplePairing().label, tor = TorState.Starting(45), busy = "Pairing"))
        compose.onNodeWithText("Connecting to Tor, 45%").assertExists()
        tap("Stop")
        assertEquals(listOf("stop"), taps)
    }

    @Test fun paired() {
        val coins = listOf(Coin("ab".repeat(32), 1, 40_000, 3), Coin("cd".repeat(32), 0, 2_000, 0))
        val reports = listOf(AddressReport.Used(address, 42_000, 5, coins), AddressReport.NeverUsed(address), AddressReport.Unknown(address, isPaid = false))
        show("paired", connected().copy(reach = Reach.Arrives, reports = reports, sentTxid = "ef".repeat(32)))
        compose.onNodeWithText("118204, 12 minutes ago").assertExists()
        compose.onNodeWithText("0.00042000 tBTC").assertExists()
        // An address the Dojo can't look up must never read as empty.
        compose.onNodeWithText("Unknown", substring = true).assertExists()
        compose.onNodeWithText("0.00000000", substring = true).assertDoesNotExist()
        tap("Test messages between Dojos")
        type("Testnet addresses", "x")
        tap("Look up")
        type("Signed transaction", "y")
        tap("Send to the network")
        tap("Forget this Dojo")
        compose.onNodeWithText("Forget").performClick()
        assertEquals(listOf("reach", "look up x", "send y", "forget"), taps)
    }

    @Test fun behind() {
        show("behind", connected(60 * 30).copy(soroban = SorobanCheck.NotShared))
        compose.onNodeWithText("This Dojo may be behind").assertExists()
        compose.onNodeWithText("Test messages between Dojos").assertDoesNotExist()
    }

    private val code = "PM8T" + "J".repeat(112)
    private val listings = Listings(
        listOf(
            Listing(code, samplePairing(), "Alice", "SG", true),
            Listing(code.replace('J', 'K'), samplePairing(), "Bob", "CH", true),
            Listing(code.replace('J', 'L'), samplePairing(), null, null, false),
        ),
        15, 1,
    )

    private fun picture(): ByteArray {
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(90, 150, 70)) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private val owners get() = mapOf(code to Owner("+alice", decodePicture(picture())), code.replace('J', 'L') to Owner())

    @Test fun dojoBay() {
        show("dojo-bay", Screen(listings = listings, owners = owners))
        compose.onNodeWithText("Signed by +alice · Running · SG").assertExists()
        compose.onNodeWithText("Signed by PM8TKKKK…KKKK · Running · CH").assertExists()
        tap("Alice")
        assertEquals(listOf("choose Alice"), taps)
    }

    @Test fun chosen() {
        show("chosen", Screen(listings = listings, chosen = listings.testnet[0], owners = owners))
        compose.onNodeWithText("+alice").assertExists()
        // The whole code, to compare with one from the owner.
        compose.onNodeWithText(code.chunked(4).joinToString(" ")).assertExists()
        tap("Connect to this Dojo")
        assertEquals(listOf("pair dojoba…u2yd.onion"), taps)
    }

    @Test fun chosenWithoutPayNym() {
        show("chosen-unknown", Screen(listings = listings, chosen = listings.testnet[2], owners = owners))
        compose.onNodeWithText("Not found").assertExists()
        compose.onNodeWithText("Connect to this Dojo").assertExists()
    }

    @Test fun picturesAreChecked() {
        assertEquals(300, decodePicture(picture())?.width)
        assertNull(decodePicture(null))
        assertNull(decodePicture(picture().copyOf(20)))
        assertNull(decodePicture("not a picture".toByteArray()))
    }
}
