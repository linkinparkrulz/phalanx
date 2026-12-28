package app.phalanx.messagingtest

import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.phalanx.collaboration.CollaborationError
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationSessionType
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.dojo.TorState
import app.phalanx.signer.FakeKeys
import app.phalanx.signer.SealKeys
import app.phalanx.walletcreation.WalletProgress
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.net.InetSocketAddress
import javax.crypto.spec.SecretKeySpec

/** Robolectric has no Keystore. */
fun testKey() = SecretKeySpec(ByteArray(32) { 7 }, "AES")

@Suppress("UNUSED_PARAMETER")
fun testVaultKeys(person: String): SealKeys = FakeKeys()

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1100dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()

    private val taps = mutableListOf<String>()
    private val actions = Actions(
        open = { taps += "open $it" },
        chooseName = { taps += "name $it" },
        addPerson = { taps += "add $it" },
        useRelay = { taps += "relay $it" },
        findRelays = { taps += "find" },
        listen = { taps += "listen $it" },
        createWallet = { name, threshold, people -> taps += "create $name $threshold ${people.map { it.take(5) }}" },
        accept = { taps += "accept" },
        decline = { taps += "decline" },
        cancel = { taps += "cancel" },
        confirmCode = { _, code -> taps += "same $code" },
        codeIsDifferent = { taps += "different" },
        delete = { taps += "delete" },
        share = { taps += "share $it" },
    )
    private val relay = ThreePhonesTest.RELAY
    private val alice = Card("Alice", "PM8T" + "A".repeat(112), relay)
    private val bob = Card("Bob", "PM8TB" + "J".repeat(111), relay)
    private val charlie = Card("Charlie", "PM8TC" + "K".repeat(111), relay)
    private val home = Screen(
        Page.Home, alice, listOf(bob, charlie), isListening = true, tor = TorState.On(InetSocketAddress(0)), relay = TransportState.CONNECTED,
    )

    private fun session(state: CollaborationState, self: Card, vararg accepted: Card): CollaborationSession {
        val now = System.currentTimeMillis()
        val people = listOf(alice, bob, charlie).map { ParticipantId(it.code) }
        val terms = WalletTerms("Family Vault", 2, people, "testnet4", now, now + 29 * 60_000 + 30_000)
        val ids = accepted.map { ParticipantId(it.code) }.toSet()
        return CollaborationSession(
            SessionId("ab".repeat(32)), CollaborationSessionType.WALLET_CREATION, state, ParticipantId(self.code), terms, ids,
            wallets = if (state == CollaborationState.COMPLETED) ids.associateWith { "hash" } else emptyMap(),
        )
    }

    private fun Screen.showing(session: CollaborationSession) = copy(page = Page.Session(session.id), sessions = listOf(session))

    private fun show(name: String, screen: Screen) {
        compose.setContent { PhalanxTheme(notice = NOTICE) { TestApp(screen, actions) } }
        compose.onRoot().captureRoboImage("build/screens/$name.png")
    }

    private fun tap(text: String) = compose.onAllNodesWithText(text).onLast().performScrollTo().performClick()

    private fun type(field: String, text: String) = compose.onNode(hasSetTextAction() and hasText(field)).performScrollTo().performTextInput(text)

    @Test fun name() {
        show("1-name", Screen(Page.Name))
        tap("Licenses")
        type("Your name", "Alice")
        tap("Create test identity")
        assertEquals(listOf("open Licenses", "name Alice"), taps)
    }

    @Test fun licenses() {
        show("licenses", Screen(Page.Licenses))
        compose.onNodeWithText(SOURCE, substring = true).assertExists()
        tap("Tor")
        assertEquals(listOf("open License(index=${licenseOf("Tor")})"), taps)
    }

    @Test fun licenseText() {
        show("license-tor", Screen(Page.License(licenseOf("Tor"))))
        compose.onNodeWithText("Matej Pfajfar", substring = true).assertExists()
    }

    private fun licenseOf(name: String) = License.all(RuntimeEnvironment.getApplication().resources).indexOfFirst { name in it.names }

    @Test fun homePage() {
        show("2-home", home.copy(sessions = listOf(session(CollaborationState.AWAITING_PARTICIPANTS, alice, alice, bob))))
        compose.onNodeWithText("2 of 3 accepted").assertExists()
        compose.onNodeWithText("Listening. You can switch to another app").assertExists()
        tap("Listen for invitations")
        tap("Create collaborative wallet")
        assertEquals(listOf("listen false", "open NewWallet"), taps)
    }

    @Test fun anotherRelay() {
        val other = relay.replace("/rpc", "/other/rpc")
        show("home-another-soroban", home.copy(people = listOf(bob.copy(relay = other)), relay = TransportState.ERROR))
        compose.onNodeWithText("The Soroban doesn't answer. Trying again").assertExists()
        tap("Bob")
        assertEquals(listOf("relay $other"), taps)
    }

    @Test fun myCard() {
        show("3-my-card", home.copy(page = Page.MyCard))
        tap("Share my card")
        assertEquals(listOf("share ${alice.write()}"), taps)
    }

    @Test fun addPerson() {
        show("4-add-person", home.copy(page = Page.AddPerson))
        type("Card", "x")
        tap("Add")
        assertEquals(listOf("add x"), taps)
    }

    @Test fun relays() {
        show("5-soroban", home.copy(page = Page.Relay, offers = listOf(Offer("Test Dojo", relay))))
        tap("Find testnet Sorobans")
        tap("Test Dojo")
        assertEquals(listOf("find", "relay $relay"), taps)
    }

    @Test fun newWallet() {
        show("6-new-wallet", home.copy(page = Page.NewWallet))
        type("Wallet name", "Family Vault")
        tap("Bob")
        compose.onNodeWithText("Create collaborative wallet").assertIsNotEnabled()
        tap("Charlie")
        tap("Create collaborative wallet")
        assertEquals(listOf("create Family Vault 2 [PM8TB, PM8TC]"), taps)
    }

    @Test fun invited() {
        show("7-invited", home.copy(me = bob, people = listOf(alice)).showing(session(CollaborationState.AWAITING_REVIEW, bob, alice)))
        compose.onNodeWithText("Alice invites you").assertExists()
        // Bob hasn't got Charlie's card.
        compose.onNodeWithText("Someone unknown").assertExists()
        tap("Accept")
        tap("Decline")
        assertEquals(listOf("accept", "decline"), taps)
    }

    @Test fun invitedByAStranger() {
        show("invited-by-a-stranger", home.copy(me = bob, people = emptyList()).showing(session(CollaborationState.AWAITING_REVIEW, bob, alice)))
        compose.onNodeWithText("You don't have this person's card").assertExists()
    }

    @Test fun waiting() {
        show("8-waiting", home.copy(isListening = false).showing(session(CollaborationState.AWAITING_PARTICIPANTS, alice, alice, bob)))
        compose.onNodeWithText("Waiting for an answer").assertExists()
        tap("Listen")
        tap("Cancel for everyone")
        assertEquals(listOf("listen true", "cancel"), taps)
    }

    @Test fun ready() {
        show("11-ready", home.showing(session(CollaborationState.COMPLETED, alice, alice, bob, charlie)).making(made))
        compose.onNodeWithText("The wallet is ready on all 3 phones").assertExists()
        assertEquals(3, compose.onAllNodesWithText("Wallet ready").fetchSemanticsNodes().size)
        tap("Share the address")
        tap("Delete this phone's share")
        assertEquals("deleting asks first", listOf("share ${made.address}"), taps)
        compose.onNodeWithText("Delete").performClick()
        assertEquals("delete", taps.last())
    }

    private val made = WalletProgress.Made(
        "tb1ppk6swltxtaefxgxzrg5n9xrwlgzu3pq4z5ce440jgck98qlcr69q527543", "tr([a1b2c3d4]tpubD6NzVbkrYhZ4Xexample/0/*)#abcdefgh",
    )

    private fun Screen.making(progress: WalletProgress) = copy(wallets = mapOf(sessions.single().id to progress))

    @Test fun compareCode() {
        show("9-compare-code", home.showing(session(CollaborationState.IN_PROGRESS, alice, alice, bob, charlie)).making(WalletProgress.CompareCode("1A2B 3C4D 5E6F 7081", true)))
        compose.onNodeWithText("Compare the code with everyone").assertExists()
        tap("All the same")
        tap("It's different")
        assertEquals(listOf("same 1A2B 3C4D 5E6F 7081", "different"), taps)
    }

    @Test fun codeBeforeEveryoneHasIt() {
        show("code-too-early", home.showing(session(CollaborationState.IN_PROGRESS, alice, alice, bob, charlie)).making(WalletProgress.CompareCode("1A2B 3C4D 5E6F 7081", false)))
        compose.onNodeWithText("All the same").assertDoesNotExist()
    }

    @Test fun finishing() {
        show("10-finishing", home.showing(session(CollaborationState.IN_PROGRESS, alice, alice, bob, charlie)).making(WalletProgress.Finishing))
        compose.onNodeWithText("Finishing. 0 of 3 wallets are ready").assertExists()
    }

    @Test fun failed() {
        val session = session(CollaborationState.FAILED, alice, alice, bob, charlie)
            .copy(endedBy = ParticipantId(alice.code), error = CollaborationError.SETUP_FAILED, reason = "${bob.code} was sent a different plan for this wallet.")
        show("failed", home.showing(session))
        compose.onNodeWithText("Bob was sent a different plan for this wallet.").assertExists()
        tap("Remove from the list")
        assertEquals(listOf("delete"), taps)
    }

    @Test fun completedByTheEarlierVersion() {
        show("earlier-version", home.showing(session(CollaborationState.COMPLETED, alice, alice, bob, charlie).copy(wallets = emptyMap())))
        compose.onNodeWithText("Everyone accepted. The earlier app version made no wallet").assertExists()
        tap("Remove from the list")
        assertEquals(listOf("delete"), taps)
    }
}
