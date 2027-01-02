package app.phalanx.wallet

import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationSessionType
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.collaboration.WalletTerms
import app.phalanx.dojo.PayNymProfile
import app.phalanx.dojo.TorState
import app.phalanx.phone.Card
import app.phalanx.phone.Page
import app.phalanx.phone.Screen
import app.phalanx.phone.Server
import app.phalanx.proposals.Coins
import app.phalanx.proposals.Offer
import app.phalanx.proposals.SharedPayment
import app.phalanx.proposals.SharedWallet
import app.phalanx.proposals.WalletCoin
import app.phalanx.proposals.WalletEvent
import app.phalanx.signer.Answer
import app.phalanx.signer.Chain
import app.phalanx.signer.Coin
import app.phalanx.signer.Output
import app.phalanx.signer.OutputOwner
import app.phalanx.signer.Payment
import app.phalanx.signer.Proposal
import app.phalanx.signer.Quote
import app.phalanx.walletcreation.WalletProgress
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.net.InetSocketAddress
import javax.crypto.spec.SecretKeySpec

/** Made-up people and wallets. The addresses are the examples of the Bitcoin documents, so nobody can spend from them. */
object Samples {
    /** 27 December 2026, 14:00 UTC, so that pictures don't change from day to day. */
    private const val NOW = 1_798_380_000L
    const val RELAY = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/rpc"
    const val SHOP = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"
    private const val ADDRESS = "tb1ppk6swltxtaefxgxzrg5n9xrwlgzu3pq4z5ce440jgck98qlcr69q527543"

    val me = Card("Jo", "PM8T" + "A".repeat(112), RELAY)
    val bob = Card("Bob", "PM8TB" + "J".repeat(111), RELAY)
    val charlie = Card("Charlie", "PM8TC" + "K".repeat(111), RELAY)
    private val dana = Card("Dana", "PM8TD" + "L".repeat(111))
    private val erin = Card("Erin", "PM8TE" + "M".repeat(111))

    private fun coin(id: Char, sats: Int, chain: Chain = Chain.RECEIVE) = Coin("$id".repeat(64), 0u, sats.toULong(), chain, 0u)

    fun session(id: String, name: String, state: CollaborationState, threshold: Int, vararg people: Card, accepted: List<Card> = people.toList()): CollaborationSession {
        val terms = WalletTerms(name, threshold, people.map { ParticipantId(it.code) }, "testnet4", NOW * 1000, NOW * 1000 + 30 * 60_000, RELAY)
        val ids = accepted.map { ParticipantId(it.code) }.toSet()
        return CollaborationSession(
            SessionId(id.repeat(32)), CollaborationSessionType.WALLET_CREATION, state, ParticipantId(me.code), terms, ids,
            wallets = if (state == CollaborationState.COMPLETED) ids.associateWith { "hash" } else emptyMap(),
        )
    }

    val family = session("a1", "Family Vault", CollaborationState.COMPLETED, 2, me, bob, charlie)
    val club = session("b2", "Club Funds", CollaborationState.COMPLETED, 3, bob, me, charlie, dana, erin)
    val invitation = session("c3", "Trip Fund", CollaborationState.AWAITING_REVIEW, 2, bob, me, accepted = listOf(bob))
    val setup = session("d4", "Boat Share", CollaborationState.IN_PROGRESS, 2, me, bob, charlie)

    fun payment(id: String, proposer: Card, answer: Answer, change: Proposal.() -> Proposal = { this }) = SharedPayment(
        Proposal(
            id, proposer.code, id.take(1).repeat(64), listOf(coin('e', 7_000_000)),
            listOf(Output(SHOP, "0014", 1_250_000u, OutputOwner.SomeoneElse), Output(ADDRESS, "5120", 5_749_620u, OutputOwner.Change(1u))),
            380u, 2.0, listOf(me.code, bob.code), if (answer == Answer.APPROVED) listOf(me.code) else listOf(proposer.code), emptyList(), answer, null,
        ).change(),
        isMine = proposer == me,
    )

    /** Bob asks, and I haven't answered. */
    val asked = payment("9f", bob, Answer.NOT_YET)

    val coins = Coins(
        listOf(WalletCoin(coin('e', 7_000_000), 12), WalletCoin(coin('d', 4_840_000, Chain.CHANGE), 301), WalletCoin(coin('c', 250_000), 0)),
        3u, 1u, ADDRESS, 4,
        history = listOf(
            WalletEvent("c".repeat(64), 250_000, NOW - 1_200, null),
            WalletEvent("e".repeat(64), 7_000_000, NOW - 8_000, 112_480),
            WalletEvent("d".repeat(64), -1_160_310, NOW - 200_000, 112_191),
            WalletEvent("b".repeat(64), 6_000_310, NOW - 260_000, 112_090),
        ),
    )
    private val clubCoins = Coins(listOf(WalletCoin(coin('f', 312_500), 40)), 1u, 0u, ADDRESS, 4, history = listOf(WalletEvent("f".repeat(64), 312_500, NOW - 90_000, 112_440)))
    private val made = WalletProgress.Made(ADDRESS, "tr([a1b2c3d4]tpubD6NzVbkrYhZ4Xexample/0/*)#abcdefgh")

    /** Before anything is made. */
    val connected = Screen(
        Page.Home, me, listOf(bob, charlie), listOf(Card("+quietmeadow7", dana.code)), isListening = true, tor = TorState.On(InetSocketAddress(0)),
        connections = mapOf(RELAY to TransportState.CONNECTED), dojo = "abcdef…wxyz.onion",
        payNyms = mapOf(me.code to PayNymProfile("+calmharbor12", null), bob.code to PayNymProfile("+frostyriver42", null)),
    )

    val screen = connected.copy(
        sessions = listOf(family, club, invitation, setup),
        wallets = mapOf(family.id to made, club.id to made, setup.id to WalletProgress.CompareCode("7H2K-Q9TM", everyoneMatches = true)),
        payments = mapOf(family.id to SharedWallet(listOf(asked, payment("d0", me, Answer.APPROVED)), coins), club.id to SharedWallet(coins = clubCoins)),
        saved = mapOf(family.id.value to ", ", club.id.value to ", , , "), savedAt = NOW * 1000, hasBackupPassword = true,
    )

    /** A payment that waits for a block. */
    val sending = WalletEvent("8".repeat(64), -1_250_380, NOW - 600, null)

    /** [sending] is on its way, and Bob asks three of the club for another payment. */
    val sent = screen.copy(
        payments = mapOf(
            family.id to SharedWallet(listOf(payment("88", bob, Answer.APPROVED).copy(sentBy = ParticipantId(bob.code))), coins.copy(history = listOf(sending) + coins.history)),
            club.id to SharedWallet(listOf(payment("77", bob, Answer.NOT_YET) { copy(signers = listOf(me.code, bob.code, charlie.code)) }), clubCoins),
        ),
    )

    val offer = Offer(Payment(signers = listOf(me.code, bob.code), coins = listOf(coin('e', 7_000_000)), to = SHOP, sats = 1_250_000u, feeRate = 4u, changeIndex = 1u), Quote(620u, 5_749_380u))

    val servers = listOf(Server("+silentbridge", "one", RELAY), Server("+oldlantern", "two", null), Server("+greyorchard", "three", RELAY, findsCoins = false))

    /** Every page, with something to show on it. */
    val pages = listOf(
        Page.Name, MainPage.Start, Page.Restore, Page.Dojo, Page.Relay(), Page.Relay(family.id), Page.Home, MainPage.Activity, MainPage.PayNyms, MainPage.Network, MainPage.Settings,
        Page.MyCard, Page.AddPerson, Page.Found(bob), Page.PayNym, Page.Person(bob), Page.NewWallet, Page.Session(family.id), Page.Session(club.id), Page.Session(invitation.id),
        Page.Session(setup.id), MainPage.Receive(family.id), Page.NewPayment(family.id), Page.Review(family.id, offer), Page.Payment(family.id, asked.proposal.id), Page.Payment(family.id, "d0"),
        MainPage.Transaction(family.id, "d".repeat(64)), MainPage.Participants(family.id), MainPage.Details(family.id), Page.Backup, MainPage.Dice, MainPage.Lock, Page.Licenses, Page.License(0),
        Page.Payment(family.id, "gone"),
    )

    /** One without a PIN, or as the app finds it when it starts again. */
    fun lock(isNew: Boolean = true): AppLock {
        val file = File(RuntimeEnvironment.getApplication().noBackupFilesDir, "pin")
        if (isNew) file.delete()
        return AppLock(file, { SecretKeySpec(ByteArray(32) { 1 }, "AES") })
    }

    fun Screen.on(page: Page) = copy(page = page, behind = if (page == Page.Home || page == Page.Name) emptyList() else listOf(Page.Home))
}
