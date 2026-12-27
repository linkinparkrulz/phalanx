package app.phalanx

import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Walks through the running app the way a person would, on the oldest and newest Android tested. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [26, 36])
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
        tap("No, I don't have dice")
        tap("Use a sample passphrase")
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
    fun `testnet has its own wallets and total`() {
        tap("Explore with sample wallets")
        compose.onNodeWithContentDescription("Network: connected").performClick()
        compose.onNode(hasText("Testnet") and isSelectable()).performClick()
        see("Demo — no real funds · Testnet")
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNode(hasText("Wallets") and hasClickAction()).performClick()
        see("Practice Wallet")
        compose.onNodeWithText("Family Savings").assertDoesNotExist()
        compose.onAllNodesWithContentDescription("1.50000000 tBTC").assertCountEquals(2)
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

    @Test
    fun `roll a passphrase, fix a mistake and add a seventh word`() {
        openPassphrase()
        listOf("31425", "26134", "54213", "12645", "43561").forEach { roll(it); tap("Add word") }

        // Rolled 1 where the table shows 4.
        roll("65321")
        compose.onNodeWithContentDescription("Die 5: 1").performClick()
        roll("4")
        see("usage")
        tap("Add word")
        see("fraying-exchange-shorthand-backfire-parkway-usage")
        see("6 words, 78 bits of entropy")

        tick("I wrote the passphrase down")
        tap("Add another word")
        roll("11111")
        tap("Add word")
        see("fraying-exchange-shorthand-backfire-parkway-usage-abacus")
        see("7 words, 90 bits of entropy")
        // The note on paper is out of date, so it has to be confirmed again.
        compose.onNode(hasText("Finish") and hasClickAction()).assertIsNotEnabled()
        tick("I wrote the passphrase down")
        tap("Finish")
        see("Practise rolling a passphrase")
    }

    @Test
    fun `going back keeps the words already rolled`() {
        openPassphrase()
        roll("31425")
        tap("Add word")
        see("Word 2 of 6")
        roll("26")
        compose.onNodeWithContentDescription("Back").performClick()
        see("Word 1 of 6")
        see("fraying")
        // Turning the phone restarts the screen.
        compose.activityRule.scenario.recreate()
        see("fraying")
        tap("Add word")
        see("Word 2 of 6")
        compose.onNode(hasText("Add word") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `rolls are gone after leaving`() {
        openPassphrase()
        roll("31425")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Practise rolling a passphrase")
        tap("Yes, I have dice")
        compose.onNodeWithText("fraying").assertDoesNotExist()
        compose.onNodeWithContentDescription("Die 1: empty").assertIsDisplayed()
    }

    private fun openPassphrase() {
        tap("Explore with sample wallets")
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNode(hasText("Settings") and hasClickAction()).performClick()
        tap("Practise rolling a passphrase")
        tap("Yes, I have dice")
    }

    private fun roll(digits: String) = digits.forEach {
        compose.onNodeWithContentDescription("Enter $it").performScrollTo().performClick()
        compose.waitForIdle()
    }

    private fun tap(text: String) {
        val node = compose.onNode(hasText(text) and hasClickAction())
        reveal(node, hasText(text) and hasClickAction())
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
        reveal(node, hasText(text, substring = true))
        node.assertIsDisplayed()
    }

    /** Scrolls to a node, unless it's in a dialog or the menu, which don't scroll. */
    private fun reveal(node: SemanticsNodeInteraction, matcher: SemanticsMatcher) {
        val isInScroll = compose.onAllNodes(matcher and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()
        if (isInScroll) node.performScrollTo()
    }
}
