package app.phalanx.messagingtest

import android.graphics.Bitmap
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.phalanx.backup.phones
import app.phalanx.collaboration.CollaborationError
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationSessionType
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.dojo.PayNymProfile
import app.phalanx.dojo.TorState
import app.phalanx.phone.Actions
import app.phalanx.phone.Card
import app.phalanx.phone.License
import app.phalanx.phone.Page
import app.phalanx.phone.SOURCE
import app.phalanx.phone.Screen
import app.phalanx.phone.Server
import app.phalanx.proposals.Coins
import app.phalanx.proposals.Draft
import app.phalanx.proposals.Offer
import app.phalanx.proposals.SharedPayment
import app.phalanx.proposals.SharedWallet
import app.phalanx.proposals.WalletCoin
import app.phalanx.signer.Answer
import app.phalanx.signer.Chain
import app.phalanx.signer.Coin
import app.phalanx.signer.FakeKeys
import app.phalanx.signer.Output
import app.phalanx.signer.OutputOwner
import app.phalanx.signer.Payment
import app.phalanx.signer.Proposal
import app.phalanx.signer.Quote
import app.phalanx.signer.SealKeys
import app.phalanx.walletcreation.WalletProgress
import com.github.takahirom.roborazzi.captureRoboImage
import java.io.ByteArrayOutputStream
import java.net.InetSocketAddress
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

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
        addFound = { taps += "add ${it.name}" },
        claimPayNym = { taps += "claim" },
        follow = { code, isOn -> taps += "follow ${code.take(5)} $isOn" },
        useRelay = { taps += "relay $it" },
        findServers = { taps += "find" },
        listen = { taps += "listen $it" },
        createWallet = { name, threshold, people -> taps += "create $name $threshold ${people.map { it.take(5) }}" },
        accept = { taps += "accept" },
        decline = { taps += "decline" },
        cancel = { taps += "cancel" },
        confirmCode = { _, code -> taps += "same $code" },
        codeIsDifferent = { taps += "different" },
        useDojo = { taps += "dojo $it" },
        lookUp = { taps += "look up" },
        prepare = { _, draft -> taps += "prepare ${draft.to} ${draft.sats} ${draft.feeRate} ${draft.signers.map { it.take(5) }}" },
        propose = { _, _ -> taps += "propose" },
        approve = { _, id -> taps += "approve $id" },
        refuse = { _, id -> taps += "refuse $id" },
        withdraw = { _, id -> taps += "withdraw $id" },
        send = { _, id -> taps += "send $id" },
        forget = { _, id -> taps += "forget $id" },
        delete = { taps += "delete" },
        share = { taps += "share $it" },
        acceptPhone = { _, person, code -> taps += "accept ${person.take(5)} $code" },
        makeBackup = { taps += "back up $it" },
        saveBackup = { taps += "save" },
        openBackup = { taps += "choose file" },
        restore = { taps += "restore $it" },
    )
    private val relay = ThreePhonesTest.RELAY
    private val alice = Card("Alice", "PM8T" + "A".repeat(112), relay)
    private val bob = Card("Bob", "PM8TB" + "J".repeat(111), relay)
    private val charlie = Card("Charlie", "PM8TC" + "K".repeat(111), relay)
    private val home = Screen(
        Page.Home, alice, listOf(bob, charlie), isListening = true, tor = TorState.On(InetSocketAddress(0)), connections = mapOf(relay to TransportState.CONNECTED), dojo = "abcdef…wxyz.onion",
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

    private fun tap(text: String, substring: Boolean = false) = compose.onAllNodesWithText(text, substring = substring).onLast().performScrollTo().performClick()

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
        compose.onNodeWithText("On. You can switch to another app, but don't close this one").assertExists()
        tap("Messages")
        tap("Create collaborative wallet")
        assertEquals(listOf("listen false", "open NewWallet"), taps)
    }

    @Test fun anotherDojosSoroban() {
        show("home-another-soroban", home.copy(people = listOf(bob.copy(relay = null)), connections = mapOf(relay to TransportState.ERROR), isRelayBorrowed = true))
        compose.onNodeWithText("The Soroban doesn't answer. Trying again").assertExists()
        compose.onNodeWithText("Not your Dojo's", substring = true).assertExists()
    }

    @Test fun firstStep() {
        show("2-connect-to-a-dojo", Screen(Page.Dojo, alice.copy(relay = null), servers = listOf(Server("With a Soroban", "one", relay), Server("Without a Soroban", "two", null), Server("No coins", "three", relay, findsCoins = false))))
        compose.onNodeWithText("Connect to a Dojo").assertExists()
        compose.onNodeWithContentDescription("Back").assertDoesNotExist()
        tap("Without a Soroban")
        tap("No coins")
        assertEquals(listOf("dojo two", "dojo three"), taps)
    }

    @Test fun connecting() {
        show("connecting-to-a-dojo", Screen(Page.Dojo, alice.copy(relay = null), isConnecting = true))
        compose.onNodeWithText("Find testnet Dojos").assertDoesNotExist()
    }

    @Test fun movingAWallet() {
        val session = session(CollaborationState.COMPLETED, alice, alice, bob, charlie).let { it.copy(terms = it.terms.copy(relay = relay)) }
        show("move-a-wallet", home.copy(page = Page.Relay(session.id), sessions = listOf(session)))
        compose.onNodeWithText("Everyone has to change it").assertExists()
        tap("Use the one on my card", substring = true)
        assertEquals(listOf("relay $relay"), taps)
    }

    @Test fun aWalletsSorobanIsDown() {
        val old = relay.replace("/rpc", "/old/rpc")
        val session = session(CollaborationState.COMPLETED, alice, alice, bob, charlie).let { it.copy(terms = it.terms.copy(relay = old)) }
        show("wallet-soroban-down", home.copy(connections = mapOf(relay to TransportState.CONNECTED, old to TransportState.ERROR)).showing(session).making(made))
        compose.onNodeWithText("This wallet's Soroban doesn't answer").assertExists()
        tap("Carries this wallet's messages", substring = true)
        assertEquals(listOf("open ${Page.Relay(session.id)}"), taps)
    }

    @Test fun myCard() {
        show("3-my-card", home.copy(page = Page.MyCard))
        tap("Share my card")
        assertEquals(listOf("share ${alice.write()}"), taps)
    }

    @Test fun addPerson() {
        show("4-add-person", home.copy(page = Page.AddPerson))
        type("Card, +name or payment code", "x")
        tap("Add")
        assertEquals(listOf("add x"), taps)
    }

    /** Stands in for a picture from the directory. */
    private fun picture(color: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }
        return ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
    }

    private val payNyms = mapOf(bob.code to PayNymProfile("+frostyriver42", picture(0xFF4F9070.toInt())), charlie.code to PayNymProfile(null, picture(0xFFC09A58.toInt())))

    @Test fun payNymsAtHome() {
        show("paynym-home", home.copy(payNyms = payNyms))
        compose.onNodeWithText("+frostyriver42", substring = true).assertExists()
        tap("PayNym")
        assertEquals(listOf("open PayNym"), taps)
    }

    private val named = payNyms + (alice.code to PayNymProfile("+quietfrog1", null))
    private val rock = Card("+rockyshore9", "PM8TR" + "M".repeat(111))

    @Test fun followedAtHome() {
        show("follow-home", home.copy(payNyms = named, follows = listOf(rock, Card("+frostyriver42", bob.code))))
        compose.onNodeWithText("+frostyriver42 · PM8TBJJJ…JJJJ · Following").assertExists()
        tap("+rockyshore9")
        assertEquals(listOf("open ${Page.Person(rock)}"), taps)
    }

    @Test fun followingIsConfirmed() {
        show("follow-person", home.copy(page = Page.Person(bob), payNyms = named))
        tap("Follow")
        assertEquals(emptyList<String>(), taps)
        compose.onAllNodesWithText("Follow").onLast().performClick()
        assertEquals(listOf("follow PM8TB true"), taps)
    }

    @Test fun unfollow() {
        show("follow-followed", home.copy(page = Page.Person(rock), payNyms = named, follows = listOf(rock)))
        tap("Unfollow")
        assertEquals(listOf("follow PM8TR false"), taps)
    }

    @Test fun followingNeedsMyOwn() {
        show("follow-unclaimed", home.copy(page = Page.Person(bob), payNyms = payNyms))
        compose.onNodeWithText("Follow").assertDoesNotExist()
        tap("My PayNym")
        assertEquals(listOf("open PayNym"), taps)
    }

    @Test fun someoneWithoutAPayNym() {
        show("follow-nobody", home.copy(page = Page.Person(charlie), payNyms = named))
        compose.onNodeWithText("Only a claimed PayNym can be followed.").assertExists()
        compose.onNodeWithText("Follow").assertDoesNotExist()
    }

    @Test fun followedInNewWallet() {
        show("follow-new-wallet", home.copy(page = Page.NewWallet, people = listOf(bob), payNyms = named, follows = listOf(rock)))
        type("Wallet name", "Vault")
        tap("Bob")
        tap("+rockyshore9")
        tap("Create collaborative wallet")
        assertEquals(listOf("create Vault 2 [PM8TB, PM8TR]"), taps)
    }

    @Test fun claimingIsConfirmed() {
        show("paynym-mine", home.copy(page = Page.PayNym, payNyms = mapOf(alice.code to PayNymProfile(null, picture(0xFF6FA84F.toInt())))))
        tap("Claim my PayNym")
        assertEquals(emptyList<String>(), taps)
        compose.onNodeWithText("Claim").performClick()
        assertEquals(listOf("claim"), taps)
    }

    @Test fun claimed() {
        show("paynym-claimed", home.copy(page = Page.PayNym, payNyms = mapOf(alice.code to PayNymProfile("+quietfrog1", null))))
        compose.onNodeWithText("+quietfrog1").assertExists()
        compose.onNodeWithText("Claim my PayNym").assertDoesNotExist()
    }

    @Test fun foundPerson() {
        show("paynym-found", home.copy(page = Page.Found(Card("+frostyriver42", bob.code)), people = emptyList(), payNyms = payNyms))
        compose.onNodeWithText("without their card", substring = true).assertExists()
        tap("Add this person")
        assertEquals(listOf("add +frostyriver42"), taps)
    }

    @Test fun unknownSoroban() {
        show("paynym-new-wallet", home.copy(page = Page.NewWallet, people = listOf(bob.copy(relay = null), charlie), payNyms = payNyms))
        compose.onNodeWithText("Invited by PayNym alone").assertDoesNotExist()
        tap("Bob")
        compose.onNodeWithText("Invited by PayNym alone").assertExists()
    }

    @Test fun lookingForSomeone() {
        val waiting = session(CollaborationState.AWAITING_PARTICIPANTS, alice, alice, bob, charlie).copy(accepted = setOf(ParticipantId(alice.code)), reached = setOf(ParticipantId(charlie.code)))
        show("looking-for-someone", home.copy(people = listOf(bob.copy(relay = null), charlie), payNyms = payNyms).showing(waiting))
        compose.onNodeWithText("Looking for", substring = true).assertExists()
        compose.onNodeWithText("Not reached yet").assertExists()
        compose.onNodeWithText("Has the invitation").assertExists()
    }

    @Test fun aMeetingPlaceOnMyCard() {
        show("card-meeting-place", home.copy(page = Page.MyCard, meeting = relay.replace("/rpc", "/other/rpc")))
        compose.onNodeWithText("Also looks at").assertExists()
    }

    @Test fun aPayNymNamesAStranger() {
        show("paynym-invitation", home.copy(people = emptyList(), payNyms = mapOf(alice.code to PayNymProfile("+quietfrog1", null)), me = bob).showing(session(CollaborationState.AWAITING_REVIEW, bob, alice)))
        compose.onNodeWithText("+quietfrog1 invites you", substring = true).assertExists()
        compose.onNodeWithText("You haven't added this person").assertExists()
    }

    @Test fun relays() {
        show("5-soroban", home.copy(page = Page.Relay(), servers = listOf(Server("Test Dojo", "pairing", relay), Server("Without a Soroban", "pairing", null))))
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
        compose.onNodeWithText("You haven't added this person").assertExists()
    }

    @Test fun waiting() {
        show("8-waiting", home.copy(isListening = false).showing(session(CollaborationState.AWAITING_PARTICIPANTS, alice, alice, bob)))
        compose.onNodeWithText("Not reached yet").assertExists()
        tap("Turn on")
        tap("Cancel for everyone")
        assertEquals(listOf("listen true", "cancel"), taps)
    }

    @Test fun noConnection() {
        val screen = home.copy(tor = TorState.Off, listeningProblem = "Tor isn't connected.")
        show("no-connection", screen.showing(session(CollaborationState.AWAITING_PARTICIPANTS, alice, alice, bob)))
        compose.onNodeWithText("Messages don't get through").assertExists()
        compose.onNodeWithText("Turn on").assertDoesNotExist()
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

    private val shop = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"
    private val coin = Coin("ab".repeat(32), 0u, 100_000u, Chain.RECEIVE, 0u)
    private val coins = Coins(listOf(WalletCoin(coin, 3), WalletCoin(coin.copy(vout = 1u, sats = 20_000u), 0)), 1u, 0u, "tb1p" + "q".repeat(58), 2)

    private fun payment(proposer: Card, answer: Answer, change: Proposal.() -> Proposal = { this }) = SharedPayment(
        Proposal(
            "p1", proposer.code, "cd".repeat(32), listOf(coin),
            listOf(Output(shop, "", 60_000u, OutputOwner.SomeoneElse), Output("tb1p" + "z".repeat(58), "", 39_694u, OutputOwner.Change(0u))),
            306u, 2.0, listOf(alice.code, bob.code), emptyList(), emptyList(), answer, null,
        ).change(),
        isMine = true,
    )

    private fun paying(vararg payments: SharedPayment, page: (SessionId) -> Page = { Page.Session(it) }): Screen {
        val session = session(CollaborationState.COMPLETED, alice, alice, bob, charlie)
        return home.showing(session).making(made)
            .copy(page = page(session.id), dojo = "abcdef…wxyz.onion", payments = mapOf(session.id to SharedWallet(payments.toList(), coins)))
    }

    private fun showPayment(name: String, payment: SharedPayment, change: Screen.() -> Screen = { this }) =
        show(name, paying(payment) { Page.Payment(it, payment.proposal.id) }.change())

    @Test fun dojos() {
        show("12-dojo", home.copy(page = Page.Dojo, servers = listOf(Server("Behind", "other", null, findsCoins = false), Server("Test Dojo", "pairing", null))))
        tap("Test Dojo")
        compose.onNodeWithText("Not working now").assertExists()
        assertEquals(listOf("dojo pairing"), taps)
    }

    private val finished = session(CollaborationState.COMPLETED, alice, alice, bob, charlie)
        .run { copy(devices = terms.participants.associateWith { "key of ${it.value.take(5)}" }) }
    private val code = "1A2B 3C4D 5E6F 7081"

    @Test fun backupNeeded() {
        show("19-backup-needed", home.copy(sessions = listOf(finished)))
        compose.onNodeWithText("If this phone is lost, your share of Family Vault is gone.").assertExists()
        tap("Back up")
        assertEquals(listOf("open Backup"), taps)
    }

    @Test fun firstBackup() {
        show("20-backup", home.copy(page = Page.Backup, sessions = listOf(finished)))
        type("Password", "crumb-otter")
        compose.onNodeWithText("This is short. Someone who gets the file could guess it.").assertExists()
        type("The same password again", "crumb-other")
        compose.onNodeWithText("The two are different.").assertExists()
        compose.onNodeWithText("Make the backup").assertIsNotEnabled()
    }

    @Test fun savingTheBackup() {
        show("21-save-backup", home.copy(page = Page.Backup, sessions = listOf(finished), newBackup = "{}"))
        tap("Choose where to save it")
        assertEquals(listOf("save"), taps)
    }

    @Test fun laterBackup() {
        val saved = mapOf(finished.id.value to finished.copy(devices = finished.devices + (ParticipantId(bob.code) to "his old key")).phones())
        show("backup-out-of-date", home.copy(page = Page.Backup, sessions = listOf(finished), hasBackupPassword = true, savedAt = 1_766_966_400_000, saved = saved))
        compose.onNodeWithText("Missing or out of date").assertExists()
        tap("Make a new backup")
        tap("Use another password")
        type("Password", "a")
        type("The same password again", "a")
        tap("Make the backup")
        assertEquals(listOf("back up null", "back up a"), taps)
    }

    @Test fun restoring() {
        show("22-restore", Screen(Page.Restore, chosenBackup = "{}"))
        type("The backup's password", "secret")
        tap("Restore")
        tap("Choose another file")
        assertEquals(listOf("restore secret", "choose file"), taps)
    }

    @Test fun restoredWallet() {
        val session = finished.copy(awaiting = setOf(ParticipantId(alice.code), ParticipantId(charlie.code)), self = ParticipantId(bob.code))
        val wallet = SharedWallet(coins = coins, isLinking = true, myPhoneCode = code)
        show("23-restored", home.copy(me = bob, people = listOf(alice, charlie)).showing(session).making(made).copy(payments = mapOf(session.id to wallet)))
        compose.onNodeWithText("Restored. The others have to accept this phone").assertExists()
        compose.onNodeWithText("120,000 tsats").assertExists()
        compose.onNodeWithText("New payment").assertDoesNotExist()
        assertEquals(2, compose.onAllNodesWithText("Hasn't accepted this phone").fetchSemanticsNodes().size)
    }

    @Test fun someoneCameBack() {
        val session = finished.copy(newPhones = mapOf(ParticipantId(bob.code) to "new key"))
        show("24-accept-phone", home.showing(session).making(made).copy(payments = mapOf(session.id to SharedWallet(coins = coins, newPhones = mapOf(bob.code to code)))))
        compose.onNodeWithText("New phone, not accepted yet").assertExists()
        tap("It's the same code. Accept")
        assertEquals(listOf("accept PM8TB $code"), taps)
    }

    @Test fun aDojoMissesSomething() {
        val screen = paying()
        show("dojo-misses-coins", screen.copy(payments = mapOf(screen.sessions.single().id to SharedWallet(coins = coins.copy(list = emptyList(), missesPast = true)))))
        tap("Choose a Dojo")
        assertEquals(listOf("open Dojo"), taps)
    }

    @Test fun walletWithCoins() {
        show("13-wallet", paying(payment(bob, Answer.NOT_YET).copy(isMine = false)))
        compose.onNodeWithText("120,000 tsats").assertExists()
        compose.onNodeWithText("Bob asks for your approval").assertExists()
        compose.onNodeWithText("A payment needs your approval").assertExists()
        tap("Look up the coins")
        tap("Bob asks for your approval")
        tap("New payment")
        assertEquals("look up", taps.first())
        assertEquals(3, taps.size)
    }

    @Test fun newPayment() {
        show("14-new-payment", paying { Page.NewPayment(it) })
        compose.onNodeWithText("Check the payment").assertIsNotEnabled()
        type("Testnet address to pay", shop)
        type("Amount", "60000")
        tap("Bob")
        tap("Check the payment")
        assertEquals(listOf("prepare $shop 60000 2 [PM8TA, PM8TB]"), taps)
    }

    @Test fun review() {
        val offer = Offer(Payment(listOf(coin), shop, 60_000u, 2u, 0u, listOf(alice.code, bob.code)), Quote(306u, 39_694u))
        show("15-check", paying { Page.Review(it, offer) })
        compose.onNodeWithText("The fee is high").assertDoesNotExist()
        tap("Approve and ask Bob")
        assertEquals(listOf("propose"), taps)
    }

    @Test fun approving() {
        showPayment("16-approve", payment(bob, Answer.NOT_YET).copy(isMine = false))
        tap("Approve")
        tap("Refuse")
        assertEquals(listOf("approve p1", "refuse p1"), taps)
    }

    @Test fun approvingSomethingStrange() {
        val strange = payment(bob, Answer.NOT_YET) { copy(outputs = outputs + Output(null, "6a00", 0u, OutputOwner.SomeoneElse), feeSats = 30_000u) }
        showPayment("approve-something-strange", strange.copy(isMine = false, isChangeFar = true))
        for (warning in listOf("The fee is high", "It pays to something unusual", "The rest goes to a far address")) compose.onNodeWithText(warning).assertExists()
    }

    @Test fun waitingForApproval() {
        showPayment("17-waiting", payment(alice, Answer.APPROVED))
        compose.onNodeWithText("Waiting for Bob").assertExists()
        tap("Cancel the payment")
        assertEquals(listOf("withdraw p1"), taps)
    }

    @Test fun refused() {
        showPayment("refused", payment(alice, Answer.APPROVED) { copy(refusedBy = listOf(bob.code)) })
        compose.onNodeWithText("Bob refused it").assertExists()
    }

    @Test fun signedButNotSent() {
        showPayment("signed-but-not-sent", payment(alice, Answer.APPROVED) { copy(signedTx = "0200") }) { copy(problem = "There was no answer in time.") }
        tap("Send it now")
        tap("Share the signed transaction")
        assertEquals(listOf("send p1", "share 0200"), taps)
    }

    @Test fun sent() {
        showPayment("18-sent", payment(alice, Answer.APPROVED) { copy(signedTx = "0200") }.copy(sentBy = ParticipantId(alice.code)))
        compose.onNodeWithText("Sent to the network").assertExists()
        tap("Remove from the list")
        assertEquals(listOf("forget p1"), taps)
    }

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
