package app.phalanx.wallet

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import app.phalanx.model.Denomination
import app.phalanx.phone.Actions
import app.phalanx.phone.Page
import app.phalanx.phone.Screen
import app.phalanx.proposals.SharedWallet
import app.phalanx.wallet.Samples.on
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1600dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val taps = mutableListOf<String>()
    private var screen by mutableStateOf(Samples.screen)
    private var settings by mutableStateOf(Settings())
    private val dice = Dice()
    private val lock by lazy { Samples.lock() }

    /** Goes to pages like the phone does. */
    private val actions = Actions(
        open = { taps += "open $it"; screen = if (it == Page.Home) screen.on(it) else screen.copy(page = it, behind = screen.behind + screen.page) },
        back = { taps += "back"; screen = screen.copy(page = screen.behind.last(), behind = screen.behind.dropLast(1)) },
        chooseName = { taps += "name $it" },
        createWallet = { name, threshold, people -> taps += "create $name $threshold ${people.map { it.take(5) }}" },
        prepare = { _, draft -> taps += "prepare ${draft.to} ${draft.sats} ${draft.feeRate} ${draft.signers.map { it.take(5) }}" },
        propose = { _, _ -> taps += "propose" },
        approve = { _, id -> taps += "approve $id" },
        lookUp = { taps += "look up" },
        share = { taps += "share $it" },
        makeBackup = { taps += "back up $it" },
    )

    private fun show(page: Page, from: Screen = Samples.screen) {
        screen = from.on(page)
        compose.setContent { PhalanxApp(screen, actions, settings, { settings = it(settings) }, dice, lock) }
    }

    /** The last one on the page, scrolled to if it can be. The bars and the main action always stay in view. */
    private fun tap(text: String) {
        val node = compose.onAllNodesWithText(text).onLast()
        if (generateSequence(node.fetchSemanticsNode()) { it.parent }.any { SemanticsActions.ScrollBy in it.config }) node.performScrollTo()
        node.performClick()
    }

    private fun field(name: String) = compose.onNode(hasSetTextAction() and hasText(name))

    private fun type(name: String, text: String) = field(name).performScrollTo().performTextInput(text)

    private fun onEveryPage(check: (Page) -> Unit) {
        show(Samples.pages.first())
        for (page in Samples.pages) {
            dice.forget()
            dice.model.begin()
            screen = Samples.screen.on(page)
            compose.waitForIdle()
            check(page)
        }
    }

    private fun nodes(): List<SemanticsNode> {
        fun collect(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::collect)
        return compose.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap(::collect)
    }

    private fun words(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
        node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)

    @Test fun `every page says that it is for testnet, and names everything that can be tapped`() = onEveryPage { page ->
        compose.onNodeWithText("$NOTICE · Testnet").assertExists("$page has no notice")
        nodes().filter { SemanticsActions.OnClick in it.config }.forEach { assertTrue("$page has a nameless control", words(it).any(String::isNotBlank)) }
    }

    @Test fun `hidden balances reach neither the screen nor a screen reader`() {
        settings = Settings(hideBalances = true)
        val amount = Regex("""\d+\.\d{8}|\d{1,3}(,\d{3})+""")
        onEveryPage { page ->
            // Settings shows what each format looks like. The licenses have numbers of their own.
            if (page != MainPage.Settings && page !is Page.License) nodes().flatMap(::words).forEach { assertFalse("$page says \"$it\"", amount.containsMatchIn(it)) }
        }
    }

    @Test fun `each way through the app has a page`() {
        onEveryPage { page -> if (page != Page.Payment(Samples.family.id, "gone")) compose.onNodeWithText("This is no longer here").assertDoesNotExist() }
        val shown = Samples.pages.filterIsInstance<MainPage>().map { it::class.java.simpleName }.toSet()
        assertEquals(MainPage::class.java.declaredClasses.filter(MainPage::class.java::isAssignableFrom).map { it.simpleName }.toSet(), shown)
    }

    @Test fun `history stays under receive and send`() {
        show(Page.Session(Samples.family.id))
        tap("Receive")
        assertEquals(MainPage.Receive(Samples.family.id), screen.page)
        tap("Send")
        assertEquals(Page.NewPayment(Samples.family.id), screen.page)
        assertEquals(listOf(Page.Home, Page.Session(Samples.family.id)), screen.behind)
        tap("History")
        assertEquals(Page.Session(Samples.family.id), screen.page)
    }

    @Test fun `the address can be scanned`() {
        show(MainPage.Receive(Samples.family.id))
        assertEquals(Samples.coins.receiveAddress, scan("QR code of the address"))
        tap("Share")
        assertEquals("share ${Samples.coins.receiveAddress}", taps.last())
    }

    private fun scan(code: String): String {
        val bitmap = compose.onNodeWithContentDescription(code).performScrollTo().captureToImage().asAndroidBitmap()
        val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }
        return QRCodeReader().decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bitmap.width, bitmap.height, pixels)))).text
    }

    @Test fun `my card can be scanned`() {
        show(Page.MyCard)
        assertEquals(Samples.me.write(), scan("QR code of your card"))
    }

    @Test fun `a scanner opens wherever something can be pasted, and back leads to the same page`() {
        show(Page.Home)
        for ((page, button) in listOf(Page.Dojo to "Scan my own Dojo's pairing code", Page.Relay() to "Scan it from someone's card", Page.AddPerson to "Scan their code")) {
            screen = Samples.screen.on(page)
            compose.waitForIdle()
            tap(button)
            compose.onNodeWithText("The app needs the camera to scan a code", substring = true).assertExists()
            compose.onAllNodesWithContentDescription("Back").onLast().performClick()
            compose.onNodeWithText("The app needs the camera to scan a code", substring = true).assertDoesNotExist()
            assertEquals(page, screen.page)
        }
        screen = Samples.screen.on(Page.NewPayment(Samples.family.id))
        compose.waitForIdle()
        compose.onNodeWithContentDescription("Scan an address").performClick()
        compose.onNodeWithText("The app needs the camera to scan a code", substring = true).assertExists()
    }

    private fun enter(pin: String) = pin.forEach { tap("$it") }

    /** Checking a PIN takes a moment on another thread. */
    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    @Test fun `a PIN is set, changed and turned off`() {
        show(MainPage.Lock)
        tap("Set a PIN")
        enter("111111")
        compose.onNodeWithText("That one is easy to guess. Choose another.").assertExists()
        enter("402713")
        enter("402714")
        compose.onNodeWithText("The two were different. Start again.").assertExists()
        enter("402713")
        enter("402713")
        waitFor("The app asks for your PIN")
        assertTrue(lock.isOn && lock.isOpen)
        tap("Change the PIN")
        enter("999999")
        waitFor("That isn't your PIN.")
        enter("402713")
        waitFor("Choose a PIN of 6 digits")
        enter("830264")
        enter("830264")
        waitFor("Turn off the lock")
        tap("Turn off the lock")
        enter("402713")
        waitFor("That isn't your PIN.")
        enter("830264")
        waitFor("Set a PIN")
        assertFalse(lock.isOn)
    }

    @Test fun `a locked app shows nothing but the lock`() {
        runBlocking { lock.set("402713") }
        val closed = Samples.lock(isNew = false)
        compose.setContent { if (closed.isOpen) PhalanxApp(screen, actions, settings, {}, dice, closed) else LockScreen(closed) }
        compose.onNodeWithText("Accounts").assertDoesNotExist()
        enter("402712")
        waitFor("That isn't your PIN.")
        assertFalse(closed.isOpen)
        enter("402713")
        compose.waitUntil(10_000) { closed.isOpen }
        compose.onNodeWithText("Enter your PIN").assertDoesNotExist()
    }

    @Test fun `a wallet without a backup can't receive`() {
        show(MainPage.Receive(Samples.family.id), Samples.screen.copy(saved = emptyMap()))
        compose.onNodeWithContentDescription("QR code of the address").assertDoesNotExist()
        tap("Back up")
        assertEquals(Page.Backup, screen.page)
    }

    @Test fun `a payment in either unit`() {
        show(Page.NewPayment(Samples.family.id))
        type("To", Samples.SHOP)
        type("Amount", "0.0125")
        compose.onNodeWithText("Review").assertIsNotEnabled()
        tap("Bob")
        tap("Custom")
        field("Fee rate").performTextClearance()
        type("Fee rate", "40")
        tap("Review")
        assertEquals("prepare ${Samples.SHOP} 1250000 40 [PM8TA, PM8TB]", taps.last())
        field("0.0125").performTextClearance()
        type("Amount", "9")
        compose.onNodeWithText("Not enough to cover this and the fee").assertExists()
        compose.onNodeWithText("Review").assertIsNotEnabled()
    }

    @Test fun `sats`() {
        settings = Settings(denomination = Denomination.Sats)
        show(Page.NewPayment(Samples.family.id))
        type("To", Samples.SHOP)
        type("Amount", "1,250")
        tap("Charlie")
        tap("Review")
        assertEquals("prepare ${Samples.SHOP} 1250 4 [PM8TA, PM8TC]", taps.last())
    }

    @Test fun `nobody approves amounts that they can't see`() {
        settings = Settings(hideBalances = true)
        show(Page.Payment(Samples.family.id, Samples.asked.proposal.id))
        compose.onNodeWithText("Approve").assertDoesNotExist()
        tap("Show amounts to continue")
        tap("Approve")
        assertEquals(listOf("approve 9f"), taps)
    }

    @Test fun `arrows never claim an approval that this phone can't know of`() {
        show(Page.Home)
        compose.onNode(hasContentDescription("1 of 2 approvals")).assertExists()
        screen = Samples.sent.on(Page.Home)
        compose.onNode(hasContentDescription("approvals", substring = true)).assertDoesNotExist()
        screen = Samples.sent.on(Page.Payment(Samples.club.id, "77"))
        compose.onNodeWithText("3 approvals needed").assertExists()
        compose.onNodeWithText("Unknown").assertExists()
    }

    @Test fun `creating a wallet, with a look at something else on the way`() {
        show(Page.NewWallet, Samples.connected)
        type("Wallet name", "Trip Fund")
        tap("Continue")
        tap("2-of-2")
        tap("Continue")
        tap("Bob")
        tap("Add a person")
        compose.onNodeWithContentDescription("Back").performClick()
        compose.onNodeWithText("Choose one other person. 1 chosen.").assertExists()
        tap("Continue")
        compose.onNodeWithText("Send invitations").assertIsNotEnabled()
        tap("I know how recovery works")
        compose.onNodeWithText("Send invitations").assertIsEnabled()
        tap("Send invitations")
        assertEquals("create Trip Fund 2 [PM8TB]", taps.last())
    }

    @Test fun `what was typed is gone once its page is left`() {
        show(Page.NewWallet, Samples.connected)
        type("Wallet name", "Trip Fund")
        compose.onNodeWithContentDescription("Back").performClick()
        tap("Create a shared wallet")
        compose.onNodeWithText("Trip Fund").assertDoesNotExist()
    }

    @Test fun `a backup password from dice`() {
        show(Page.Backup, Samples.screen.copy(hasBackupPassword = false))
        tap("Choose it with dice")
        repeat(6) {
            repeat(5) { compose.onNodeWithContentDescription("Enter 1").performScrollTo().performClick() }
            tap("Add word")
        }
        compose.onNodeWithText("Make the backup with it").assertIsNotEnabled()
        tap("I wrote it down")
        tap("Make the backup with it")
        val password = List(6) { "abacus" }.joinToString("-")
        assertEquals(listOf("open Dice", "back", "back up $password"), taps)
        assertTrue("the dice are gone", dice.model.rolls.isEmpty())
    }

    @Test fun `wallets stay as their owner sorted them`() {
        val wallets = listOf(Samples.family, Samples.club)
        val moved = Settings().moving(wallets, Samples.club.id.value, -1)
        assertEquals(listOf(Samples.club, Samples.family), moved.sorted(wallets))
        assertEquals("a new one goes last", listOf(Samples.club, Samples.family, Samples.setup), moved.sorted(listOf(Samples.setup) + wallets))
    }

    @Test fun `the sum is only shown once every balance is known`() {
        show(Page.Home)
        compose.onNodeWithContentDescription("0.12152500 tBTC").assertExists()
        screen = screen.copy(payments = screen.payments + (Samples.club.id to SharedWallet()))
        compose.onNodeWithContentDescription("0.12152500 tBTC").assertDoesNotExist()
        compose.onNodeWithContentDescription("0.11840000 tBTC").assertExists()
    }

    @Test fun `activity puts what needs me first`() {
        val all = happenings(Samples.screen)
        assertEquals(
            listOf("Trip Fund", "Boat Share", "Payment from Family Vault").sorted(),
            all.filter { it.group == Group.ActionRequired }.map { it.title }.sorted(),
        )
        assertEquals("the backup is listed too", "Backup required", happenings(Samples.screen.copy(saved = emptyMap())).first().title)
    }

    @Test fun `settings are kept`() {
        val context = RuntimeEnvironment.getApplication()
        assertEquals(Settings(), SettingsStore(context).load())
        val new = Settings(hideBalances = true, blockScreenshots = true, denomination = Denomination.Sats, order = listOf("b", "a"))
        SettingsStore(context).save(new)
        assertEquals(new, SettingsStore(context).load())
    }
}
