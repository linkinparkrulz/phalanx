package app.phalanx.signingtest

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The same taps a person makes. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    private fun waitFor(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 60_000)

    private fun tap(text: String) {
        waitFor(text)
        compose.onNodeWithText(text, substring = true).performScrollTo().performClick()
    }

    @Test fun makesAWalletAndSigns() {
        tap("Make practice wallet")
        tap("They all match")
        tap("Start a payment")
        tap("Approve as Alice")
        tap("Approve as Bob")
        waitFor("Valid signature")
        tap("Try an old copy")
        waitFor("The old copy was refused")
        tap("Lose Carol's phone")
        waitFor("Carol is back on a new phone")
        tap("Delete and rebuild from words")
        waitFor("Wallet rebuilt")
        tap("Delete practice wallet")
        waitFor("Delete the practice wallet?")
        compose.onNodeWithText("Delete").performClick()
        waitFor("Make practice wallet")
    }
}
