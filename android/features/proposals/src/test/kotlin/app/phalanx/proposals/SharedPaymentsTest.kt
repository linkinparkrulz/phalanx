package app.phalanx.proposals

import app.phalanx.collaboration.InMemoryRelay
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportMessage
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Movement
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Problem
import app.phalanx.dojo.SignedTransaction
import app.phalanx.signer.Chain
import app.phalanx.signer.OutputOwner
import app.phalanx.signer.Payment
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.BeforeClass
import org.junit.Test
import app.phalanx.dojo.Coin as DojoCoin

private const val SHOP = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"

/** Real signing between phones that share nothing but a relay. The wallet is the same one in every test. */
class SharedPaymentsTest {
    private lateinit var bitcoin: FakeBitcoin

    /** Says what the test wants it to. */
    private class FakeBitcoin : Bitcoin {
        val coins = mutableMapOf<String, MutableList<DojoCoin>>()
        val broadcasts = mutableListOf<String>()
        var isIndexDown = false
        var isPaidUnloaded = false

        override suspend fun lookUp(addresses: List<String>) = addresses.map {
            val found = coins[it]
            when {
                isIndexDown -> AddressReport.Unknown(it, isPaid = isPaidUnloaded)
                found == null -> AddressReport.NeverUsed(it)
                else -> AddressReport.Used(it, found.sumOf(DojoCoin::sats), found.size, found)
            }
        }

        override suspend fun feeRate() = 2L

        override suspend fun broadcast(transaction: SignedTransaction) {
            broadcasts += transaction.txid
        }
    }

    private suspend fun pay(chain: Chain, index: UInt, sats: Long, confirmations: Int = 1) {
        val address = alice.vaults.exclusive { alice.vaults.open(id.value).address(chain, index) }
        bitcoin.coins.getOrPut(address) { mutableListOf() } += DojoCoin("%064x".format(++coin), 0, sats, confirmations)
    }

    private suspend fun offer(phone: Phones.Phone, sats: Long, vararg signers: Phones.Phone, to: String = SHOP, feeRate: Long = 2): Offer {
        phone.payments.refresh(id, bitcoin)
        return phone.payments.offer(id, Draft(to, sats, feeRate, signers.map { it.id.value }))
    }

    private suspend fun problemOf(action: suspend () -> Unit) = try {
        action()
        null
    } catch (e: PaymentProblem) {
        e.message
    }

    @Before fun start() {
        bitcoin = FakeBitcoin()
    }

    /** Leaves nothing open for the next test. */
    @After fun clear() = runBlocking {
        phones.relay.deliver = { listOf(it) }
        phones.relay.isDown = false
        for (phone in listOf(alice, bob, charlie)) {
            for (payment in phone.payments.wallets.value[id]?.payments.orEmpty()) {
                if (payment.isMine && payment.proposal.signedTx == null) phone.payments.cancel(id, payment.proposal.id)
            }
        }
        for (phone in listOf(alice, bob, charlie)) {
            phone.until(id) { wallet -> wallet.payments.none { it.stage == PaymentStage.ASKS_ME } }
            phone.payments.wallets.value.getValue(id).payments.forEach { phone.payments.forget(id, it.proposal.id) }
        }
    }

    @Test fun `one proposes, another approves, and it is sent, although phones restart at every step`() = runBlocking {
        pay(Chain.RECEIVE, 0u, 100_000)
        val offer = offer(alice, 60_000, alice, bob)
        assertEquals(40_000L, (offer.quote.feeSats + offer.quote.changeSats).toLong())
        assertTrue("looking at it tells nobody", listOf(alice, bob).all { it.payments.wallets.value.getValue(id).payments.isEmpty() })

        phones.relay.isDown = true
        val payment = alice.payments.propose(id, offer)
        assertEquals(PaymentStage.WAITING, alice.until(id, payment, PaymentStage.WAITING).stage)
        alice.off(); alice.on()
        phones.relay.isDown = false

        val asked = bob.until(id, payment, PaymentStage.ASKS_ME)
        assertFalse(asked.isMine || asked.isChangeFar)
        assertEquals(60_000L, asked.paid)
        assertEquals(offer.quote.feeSats, asked.proposal.feeSats)
        assertEquals(listOf(SHOP), asked.proposal.outputs.filter { it.owner == OutputOwner.SomeoneElse }.map { it.address })
        assertEquals("Not everyone has approved this payment yet.", problemOf { alice.payments.send(id, payment, bitcoin) })
        bob.off(); bob.on()
        bob.until(id, payment, PaymentStage.ASKS_ME)
        bob.payments.approve(id, payment)
        bob.off(); bob.on()

        alice.until(id, payment, PaymentStage.SIGNED)
        alice.off(); alice.on()
        val signed = alice.until(id, payment, PaymentStage.SIGNED)
        alice.payments.send(id, payment, bitcoin)
        assertEquals(listOf(signed.proposal.txid), bitcoin.broadcasts)
        for (phone in listOf(alice, bob)) assertEquals(alice.id, phone.until(id, payment, PaymentStage.SENT).sentBy)
        assertTrue("Charlie wasn't asked", charlie.payments.wallets.value.getValue(id).payments.isEmpty())
    }

    @Test fun `it works with loss and repeats`() = runBlocking {
        repeat(3) { pay(Chain.RECEIVE, 0u, 100_000) }
        var number = 0
        var held: InMemoryRelay.Post? = null
        phones.relay.deliver = { post ->
            synchronized(phones) {
                val late = listOfNotNull(held)
                held = null
                if (++number % 4 == 0) { held = post; late } else listOf(post) + late + post
            }
        }
        for ((number, pair) in listOf(alice to bob, bob to charlie, charlie to alice).withIndex()) {
            val (proposer, other) = pair
            // Charlie wasn't told of the first payment, so the same amount would make the very same transaction.
            val payment = proposer.payments.propose(id, offer(proposer, 10_000L + number, proposer, other))
            // Something else to say, so that a message that is held back comes out.
            other.until(id, payment, PaymentStage.ASKS_ME)
            other.payments.approve(id, payment)
            proposer.until(id, payment, PaymentStage.SIGNED)
            proposer.payments.send(id, payment, bitcoin)
        }
        assertEquals(3, bitcoin.broadcasts.toSet().size)
    }

    @Test fun `a refusal stops it, and the coins can be used again`() = runBlocking {
        pay(Chain.RECEIVE, 0u, 100_000)
        val payment = alice.payments.propose(id, offer(alice, 60_000, alice, bob))
        bob.until(id, payment, PaymentStage.ASKS_ME)
        bob.payments.refuse(id, payment)
        val refused = alice.until(id, payment, PaymentStage.REFUSED)
        assertEquals(listOf("bob"), refused.proposal.refusedBy)
        assertEquals("There isn't enough for this and the fee. Some of the coins are in another payment.", problemOf { offer(alice, 10_000, alice, bob) })
        alice.payments.cancel(id, payment)
        val next = alice.payments.propose(id, offer(alice, 10_000, alice, charlie))
        charlie.until(id, next, PaymentStage.ASKS_ME)
        charlie.payments.approve(id, next)
        alice.until(id, next, PaymentStage.SIGNED)
        Unit
    }

    @Test fun `a cancelled payment can't be approved any more`() = runBlocking {
        pay(Chain.RECEIVE, 0u, 100_000)
        val payment = alice.payments.propose(id, offer(alice, 60_000, alice, bob))
        bob.until(id, payment, PaymentStage.ASKS_ME)
        alice.payments.cancel(id, payment)
        bob.until(id, payment, PaymentStage.WITHDRAWN)
        assertEquals("This payment has changed meanwhile. Look at it again.", problemOf { bob.payments.approve(id, payment) })

        val second = alice.payments.propose(id, offer(alice, 60_000, alice, bob))
        bob.until(id, second, PaymentStage.ASKS_ME)
        phones.relay.isDown = true
        bob.payments.approve(id, second)
        alice.payments.cancel(id, second)
        phones.relay.isDown = false
        val wallet = bob.until(id) { it.problem != null }
        assertEquals("alice cancelled a payment that you had approved.", wallet.problem)
        assertEquals("his approval is out, so he isn't told that it can't happen", PaymentStage.WAITING, wallet.payments.single { it.proposal.id == second }.stage)
        assertTrue(alice.payments.wallets.value.getValue(id).payments.none { it.stage == PaymentStage.SIGNED })
    }

    @Test fun `coins are found up to the last used address, and only sound ones are spent`() = runBlocking {
        pay(Chain.RECEIVE, 0u, 5_000)
        pay(Chain.RECEIVE, 19u, 7_000)
        pay(Chain.RECEIVE, 38u, 9_000)
        pay(Chain.RECEIVE, 60u, 100_000)
        pay(Chain.CHANGE, 2u, 3_000, confirmations = 0)
        pay(Chain.RECEIVE, 1u, 50_000, confirmations = 0)
        val small = offer(alice, 8_000, alice, bob)
        val coins = alice.payments.wallets.value.getValue(id).coins!!
        assertEquals(39u to 3u, coins.nextReceive to coins.nextChange)
        assertEquals("the one at 60 is out of reach", 74_000L, coins.total)
        assertEquals(24_000L, coins.spendable)
        assertEquals(alice.vaults.exclusive { alice.vaults.open(id.value).address(Chain.RECEIVE, 39u) }, coins.receiveAddress)
        assertEquals("the biggest that is enough", listOf(38u), small.payment.coins.map { it.index })
        assertEquals(3u, small.payment.changeIndex)
        assertEquals(4, offer(alice, 23_000, alice, bob).payment.coins.size)
        assertEquals("There isn't enough for this and the fee yet. Some of the coins still wait for their first confirmation.", problemOf { offer(alice, 40_000, alice, bob) })
        alice.payments.propose(id, small)
        assertEquals("another payment has the first one", 4u, offer(alice, 1_000, alice, bob).payment.changeIndex)
        assertEquals("Another payment uses these coins by now. Start again.", problemOf { alice.payments.propose(id, small) })
    }

    @Test fun `a Dojo that has forgotten something is noticed`() = runBlocking {
        pay(Chain.RECEIVE, 2u, 1_000)
        alice.payments.refresh(id, bitcoin, Reach(3u, 0u))
        fun coins() = alice.payments.wallets.value.getValue(id).coins!!
        assertFalse(coins().missesPast)
        assertFalse(coins().isUnused)
        // An address further on was used once, but this Dojo doesn't know. Coins behind it still have to be found.
        pay(Chain.RECEIVE, 44u, 2_000)
        alice.payments.refresh(id, bitcoin, Reach(30u, 5u))
        assertEquals(3_000L, coins().total)
        assertEquals(45u to 5u, coins().nextReceive to coins().nextChange)
        assertTrue("the change is missing", coins().missesPast)
        alice.payments.refresh(id, bitcoin)
        assertEquals("not found without the backup's help", 1_000L, coins().total)
    }

    @Test fun `the history shows each transaction once, with what it did to the whole wallet`() = runBlocking {
        val (first, change) = alice.vaults.exclusive { alice.vaults.open(id.value).run { address(Chain.RECEIVE, 0u) to address(Chain.CHANGE, 0u) } }
        val received = Movement("aa", 1_000, 10, 7)
        var movements = mapOf(first to listOf(received, Movement("bb", -1_000, 20, null)), change to listOf(Movement("bb", 300, 20, null)))
        val dojo = object : Bitcoin by bitcoin {
            override suspend fun lookUp(addresses: List<String>) = addresses.map { address ->
                movements[address]?.let { AddressReport.Used(address, 0, if (address == first) 2 else 1, emptyList(), it) } ?: AddressReport.NeverUsed(address)
            }
        }
        suspend fun coins() = alice.payments.run { refresh(id, dojo); wallets.value.getValue(id).coins!! }
        assertEquals(listOf(WalletEvent("bb", -700, 20, null), WalletEvent("aa", 1_000, 10, 7)), coins().history)
        assertFalse(coins().missesHistory)
        movements = mapOf(first to listOf(received))
        assertTrue("the Dojo listed only one of two", coins().missesHistory)
    }

    @Test fun `in one block, a payment comes after the one whose coins it spends`() {
        fun order(vararg all: Movement) = history(all.toList()).map { it.txid }
        val paid = Movement("aa", 1_000, 10, 7)
        val spent = Movement("bb", -400, 10, 7, setOf("aa"))
        val last = Movement("cc", -100, 10, 7, setOf("bb"))
        assertEquals(listOf("new", "cc", "bb", "aa", "old"), order(Movement("old", 5, 9, 6), paid, last, spent, Movement("new", 5, 3, null)))
        assertEquals("a made-up circle", 2, order(spent, Movement("aa", 1, 10, 7, setOf("bb"))).size)
    }

    @Test fun `bad input and a Dojo without its index are explained`() = runBlocking {
        pay(Chain.RECEIVE, 0u, 100_000)
        for (address in listOf("", "hello", "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", SHOP.dropLast(1))) {
            assertEquals("This isn't a testnet address.", problemOf { offer(alice, 1_000, alice, bob, to = address) })
        }
        assertEquals("The amount or fee is too small.", problemOf { offer(alice, 100, alice, bob) })
        assertEquals("Enter an amount.", problemOf { offer(alice, -1, alice, bob) })
        assertTrue(problemOf { offer(alice, 1_000, alice, bob, feeRate = 5_000) }!!.startsWith("Choose a fee"))
        assertEquals("Choose exactly as many signers as the wallet needs.", problemOf { offer(alice, 1_000, alice) })
        assertEquals(SHOP, offer(alice, 1_000, alice, bob, to = " ${SHOP.uppercase()} ").payment.to)
        bitcoin.isIndexDown = true
        assertTrue(problemOf { alice.payments.refresh(id, bitcoin) }!!.startsWith("The Dojo can't look up"))
        bitcoin.isPaidUnloaded = true
        assertTrue(problemOf { alice.payments.refresh(id, bitcoin) }!!.startsWith("The Dojo knows of a payment"))
        val slow = object : Bitcoin by bitcoin {
            override suspend fun lookUp(addresses: List<String>) = throw DojoException(Problem.TimedOut)
        }
        assertTrue(problemOf { alice.payments.refresh(id, slow) }!!.startsWith("The Dojo took too long"))
    }

    /** Bob's app is changed to send Alice nonsense, and to hide change far away. */
    @Test fun `a dishonest member can't stop or trick the others`() = runBlocking {
        repeat(3) { pay(Chain.RECEIVE, 0u, 100_000) }
        phones.relay.deliver = { post ->
            val text = post.message.payload.decodeToString()
            if (post.sender == bob.id && "SIGNING" in text) {
                val changed = Regex("\"letter\":\"[^\"]+\"").replace(text, "\"letter\":\"AAAA\"")
                listOf(InMemoryRelay.Post(post.sender, post.recipient, post.message.run { TransportMessage(id, sessionId, changed.encodeToByteArray()) }))
            } else {
                listOf(post)
            }
        }
        bob.payments.propose(id, offer(bob, 1_000, bob, alice))
        assertTrue(alice.until(id) { it.problem != null }.problem!!.startsWith("This phone ignored something that bob sent"))
        phones.relay.deliver = { listOf(it) }
        val payment = alice.payments.propose(id, offer(alice, 60_000, alice, charlie))
        charlie.until(id, payment, PaymentStage.ASKS_ME)
        charlie.payments.approve(id, payment)
        alice.until(id, payment, PaymentStage.SIGNED)

        val honest = offer(charlie, 5_000, charlie, alice).payment
        val far = Payment(honest.coins, honest.to, honest.sats, honest.feeRate, 5_000u, honest.signers)
        val hidden = charlie.payments.propose(id, Offer(far, charlie.vaults.exclusive { charlie.vaults.open(id.value).quote(far) }))
        assertTrue(alice.until(id, hidden, PaymentStage.ASKS_ME).isChangeFar)
    }

    @Test fun `three open payments with many coins still fit into messages`() = runBlocking {
        repeat(90) { pay(Chain.RECEIVE, (it % 15).toUInt(), 1_000) }
        val before = phones.relay.posts.value.size
        phones.relay.isDown = true
        val payments = List(3) { alice.payments.propose(id, offer(alice, 22_000, alice, bob)) }
        assertTrue(problemOf { alice.payments.propose(id, offer(alice, 400, alice, bob)) } != null)
        phones.relay.isDown = false
        payments.forEach { bob.until(id, it, PaymentStage.ASKS_ME) }
        payments.forEach { bob.payments.approve(id, it) }
        payments.forEach { alice.until(id, it, PaymentStage.SIGNED) }
        val largest = phones.relay.posts.value.drop(before).maxOf { it.message.payload.size }
        println("The largest message had $largest bytes")
        assertTrue("$largest", largest < 48 * 1024)
    }

    @Test fun `it stops with the wallet`() = runBlocking {
        Phones().use { own ->
            val (session, people) = own.make()
            val phone = people.first()
            phone.creator.delete(session)
            assertEquals("This wallet isn't on this phone any more.", problemOf { phone.payments.refresh(session, bitcoin) })
            assertNull(phone.manager.sessions.value.find { it.id == session })
        }
    }

    companion object {
        private lateinit var phones: Phones
        private var id = SessionId("")
        private lateinit var alice: Phones.Phone
        private lateinit var bob: Phones.Phone
        private lateinit var charlie: Phones.Phone
        private var coin = 0

        @BeforeClass @JvmStatic
        fun make() = runBlocking {
            phones = Phones()
            val (session, people) = phones.make()
            id = session
            alice = people[0]
            bob = people[1]
            charlie = people[2]
        }

        @AfterClass @JvmStatic
        fun stop() = phones.close()
    }
}
