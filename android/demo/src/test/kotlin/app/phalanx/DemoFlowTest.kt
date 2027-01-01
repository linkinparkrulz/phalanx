package app.phalanx

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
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
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertTrue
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
    fun `create a wallet, then share an account with friends`() {
        tap("Create a wallet")
        tap("Continue")
        tick("I wrote the words down")
        tap("Check them")
        tap("They match")
        tap("No, I don't have dice")
        tap("Use a sample passphrase")
        tap("Create wallet")
        tap("Not now")
        see("No shared accounts yet")
        tap("Add account")
        tap("Create a shared account")
        // Sharing needs a PayNym, which was put off above.
        tap("Claim a PayNym")
        tap("Claim sample PayNym")
        type("Account name", "Trip fund")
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
        tap("Back up now")
        tick("I'll keep the file off this phone")
        tick("I know the passphrase that opens it")
        tap("Make backup")
        see("Account ready")
        tap("Open account")
        see("No transactions yet")
    }

    @Test
    fun `restore an Ashigaru backup`() {
        tap("Restore a wallet")
        tap("Ashigaru backup")
        tap("Continue")
        // Nothing can be typed, so nobody can enter a real passphrase.
        compose.onAllNodes(hasSetTextAction() and isEnabled()).assertCountEquals(0)
        tap("Open the sample file")
        see("Yumitori keeps them but can't spend from them.")
        tick("This is what I want to restore")
        tap("Continue")
        tap("Find my accounts")
        see("Kept, but not spendable")
        tap("Later")
        // Deposit and Legacy, without Postmix or Bad bank.
        compose.onAllNodesWithContentDescription("0.01540000 BTC").assertCountEquals(1)
        see("Postmix")
    }

    @Test
    fun `restore participation without a personal wallet`() {
        tap("Restore collaborative participation")
        tap("Continue")
        tap("Use sample words")
        tick("This is what I want to restore")
        tap("Continue")
        tap("Find my accounts")
        see("A lost phone's share still works")
        tap("Later")
        see("New backup required")
        see("2-of-3")
        see("To hold Bitcoin of your own and claim a PayNym")
    }

    @Test
    fun `send from a personal account`() {
        tap("Explore with sample wallets")
        tap("Deposit")
        tap("Send")
        tap("Use the sample recipient")
        type("Amount", "0.001")
        type("Label", "Lunch")
        tap("Review and send")
        see("Only you approve payments from Deposit.")
        tap("Send payment")
        see("Send this payment?")
        compose.onNode(hasText("Send") and hasClickAction()).performClick()
        see("Waiting for a block")
        tap("Lunch")
        tap("Mine a block")
        see("1 confirmation")
    }

    @Test
    fun `drag an account to move it`() {
        tap("Explore with sample wallets")
        val family = compose.onNode(hasText("Family Vault") and hasClickAction()).performScrollTo()
        val distance = family.fetchSemanticsNode().size.height
        assertTrue(top("Family Vault") < top("Business Treasury"))
        compose.onNodeWithTag("handle-family", useUnmergedTree = true).performTouchInput {
            down(center)
            repeat(10) { moveBy(Offset(0f, distance * 0.1f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue(top("Business Treasury") < top("Family Vault"))
        assertTrue(top("Family Vault") < top("Joint Account"))
        // A screen reader can do the same without dragging.
        val actions = compose.onNode(hasText("Family Vault") and hasClickAction()).fetchSemanticsNode().config[SemanticsActions.CustomActions]
        compose.runOnIdle { actions.single { it.label == "Move up" }.action() }
        compose.waitForIdle()
        assertTrue(top("Family Vault") < top("Business Treasury"))
        // Holding the row itself works too, and doesn't open it.
        compose.onNode(hasText("Family Vault") and hasClickAction()).performTouchInput {
            down(center)
            advanceEventTime(viewConfiguration.longPressTimeoutMillis + 100)
            repeat(10) { moveBy(Offset(0f, distance * 0.1f)) }
            up()
        }
        compose.waitForIdle()
        assertTrue(top("Business Treasury") < top("Family Vault"))
    }

    private fun top(account: String) =
        compose.onNode(hasText(account) and hasClickAction()).fetchSemanticsNode().positionInRoot.y

    @Test
    fun `testnet has its own wallets and total`() {
        tap("Explore with sample wallets")
        compose.onNodeWithContentDescription("Network: connected").performClick()
        compose.onNode(hasText("Testnet") and isSelectable()).performClick()
        see("Demo — no real funds · Testnet")
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNode(hasText("Accounts") and hasClickAction()).performClick()
        see("Practice Wallet")
        compose.onNodeWithText("Family Vault").assertDoesNotExist()
        // The personal total, then the account itself. Shared coins are counted apart.
        compose.onAllNodesWithContentDescription("0.02000000 tBTC").assertCountEquals(2)
        compose.onAllNodesWithContentDescription("1.50000000 tBTC").assertCountEquals(2)
    }

    @Test
    fun `offline people can read a proposal but not approve it`() {
        tap("Explore with sample wallets")
        compose.onNodeWithContentDescription("Network: connected").performClick()
        tick("Pretend to be offline")
        compose.onNodeWithContentDescription("Open menu").performClick()
        compose.onNode(hasText("Accounts") and hasClickAction()).performClick()
        see("You're offline")
        tap("Family Vault")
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
