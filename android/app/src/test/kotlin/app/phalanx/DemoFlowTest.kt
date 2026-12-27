package app.phalanx

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Walks through the running app the way a person would. */
@RunWith(RobolectricTestRunner::class)
class DemoFlowTest {
    @get:Rule
    val compose = createAndroidComposeRule<MainActivity>()

    @Test
    fun `send, approve, sign and confirm a payment`() {
        tap("Explore with sample wallets")
        tap("Joint Account")
        tap("Send")
        tap("Use the sample recipient")
        type("Amount", "0.001")
        type("Label", "Birthday")
        tap("Review")
        tap("Create proposal")
        see("Nothing is signed or sent until enough people approve.")
        tap("Approve and participate")
        tap("Approve")
        tap("Next person approves")
        see("0 of 2 signatures")
        tap("Add the next signature")
        tap("Add the next signature")
        see("The transaction is complete, but no payment has been sent.")
        tap("Broadcast")
        tap("Mine a block")
        see("The payment is in a block.")
        compose.onNodeWithContentDescription("Back").performClick()
        see("Birthday")
    }

    @Test
    fun `create an identity, then a wallet with friends`() {
        tap("Create identity")
        type("Your name", "Sam")
        tap("Continue")
        tick("I wrote the words down")
        tick("I know wallets need their own backup")
        tap("Backup is done")
        tap("Finish")
        see("No wallets yet")
        tap("Create wallet")
        type("Wallet name", "Trip fund")
        tap("Continue")
        tap("Continue")
        tick("Alice")
        tick("Bob")
        tap("Continue")
        tick("I know how recovery works")
        tap("Send invitations")
        tap("Next person accepts")
        tap("Next person accepts")
        tap("Finish agreeing")
        tap("Verify backup")
        tick("I saved the backup file off this phone")
        tick("I can open it with my passphrase")
        tap("Mark backup as checked")
        see("Wallet ready")
        tap("Open wallet")
        see("No transactions yet")
    }

    @Test
    fun `offline people can read a proposal but not approve it`() {
        tap("Explore with sample wallets")
        compose.onNodeWithContentDescription("Network: connected").performClick()
        tick("Pretend to be offline")
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNode(hasText("Wallets") and hasClickAction()).performClick()
        see("You're offline")
        tap("Family Savings")
        tap("Roof repair")
        compose.onNode(hasText("Approve and participate") and hasClickAction()).performScrollTo().assertIsNotEnabled()
    }

    private fun tap(text: String) {
        val node = compose.onNode(hasText(text) and hasClickAction())
        // Dialogs and the menu don't scroll.
        runCatching { node.performScrollTo() }
        node.performClick()
        compose.waitForIdle()
    }

    private fun tick(text: String) {
        compose.onNode(hasText(text) and isToggleable()).performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun type(field: String, text: String) =
        compose.onNode(hasText(field) and hasSetTextAction()).performScrollTo().performTextInput(text)

    private fun see(text: String) {
        val node = compose.onNodeWithText(text, substring = true)
        runCatching { node.performScrollTo() }
        node.assertIsDisplayed()
    }
}
