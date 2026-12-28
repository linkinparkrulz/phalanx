package app.phalanx.messagingtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.SessionId
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Coin
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Problem
import app.phalanx.dojo.SignedTransaction
import app.phalanx.dojo.TorState
import app.phalanx.proposals.Bitcoin
import app.phalanx.proposals.Draft
import app.phalanx.proposals.PaymentStage
import app.phalanx.signer.SealKeys
import app.phalanx.signer.VaultStore
import app.phalanx.soroban.FakeSoroban
import app.phalanx.walletcreation.WalletProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Three people with their own identity, storage and vaults, doing what their screens do. Runs on a desktop and on Android. */
@RunWith(AndroidJUnit4::class)
class ThreePhonesTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "${UUID.randomUUID()}")
    private val soroban = FakeSoroban()
    private val scopes = mutableListOf<CoroutineScope>()
    private val keys = mutableMapOf<String, SealKeys>()

    /** A Dojo that knows [coins] by address, and takes every payment. */
    private class FakeChain : Bitcoin {
        val coins = ConcurrentHashMap<String, Long>()
        val broadcasts = CopyOnWriteArrayList<String>()
        @Volatile var isDown = false

        override suspend fun lookUp(addresses: List<String>) = addresses.map { address ->
            val sats = coins[address]
            if (sats == null) AddressReport.NeverUsed(address)
            else AddressReport.Used(address, sats, 1, listOf(Coin("ab".repeat(32), 0, sats, 1)))
        }

        override suspend fun feeRate() = 2L

        override suspend fun broadcast(transaction: SignedTransaction) {
            if (isDown) throw DojoException(Problem.Unreachable)
            broadcasts += transaction.txid
        }
    }

    private val chain = FakeChain()

    private val network = object : Network {
        override val tor = MutableStateFlow<TorState>(TorState.On(InetSocketAddress(0)))
        override suspend fun connect() = Unit
        override fun http(address: String) = soroban
        override fun bitcoin(dojo: String): Bitcoin = chain
        override fun servers(): Flow<Server> = flowOf(Server("Test", DOJO, RELAY))
    }

    private fun phone(name: String): Pair<Phone, CoroutineScope> {
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1)).also { scopes += it }
        val own = File(folder, name).apply { mkdirs() }
        val vaults = VaultStore(File(own, "vaults"), keys.getOrPut(name) { testVaultKeys(own.path) })
        return Phone(Storage(own, ::testKey), vaults, network, scope, 100.milliseconds) to scope
    }

    @After fun stop() {
        scopes.forEach { it.cancel() }
        folder.deleteRecursively()
    }

    private suspend fun Phone.until(what: (Screen) -> Boolean) = withTimeoutOrNull(3.minutes) { screen.first(what) }
        ?: throw AssertionError(screen.value.run { "Waited too long: $page, $problem, ${sessions.map { listOf(it.state, it.accepted.size, it.devices.size, it.error, it.reason) }}, ${wallets.values}, $looking, $payments" })

    private suspend inline fun <reified T : WalletProgress> Phone.untilWallet(id: SessionId, crossinline what: (T) -> Boolean = { true }): T =
        until { screen -> (screen.wallets[id] as? T)?.let(what) == true }.wallets[id] as T

    private suspend fun Phone.start(name: String) = apply {
        until { it.page == Page.Name }
        // Back leads out of the licenses again, also before there is a name.
        open(Page.License(0))
        back()
        until { it.page == Page.Licenses }
        back()
        until { it.page == Page.Name }
        chooseName(name)
        until { it.me != null }
    }

    private fun Phone.card() = screen.value.me!!.write()

    private suspend fun meet(alice: Phone, bob: Phone, charlie: Phone) {
        alice.findServers()
        alice.useRelay(alice.until { it.servers.isNotEmpty() }.servers.single().relay!!)
        alice.until { it.me?.relay == RELAY }
        for (other in listOf(bob, charlie)) {
            other.addPerson("Here you go: ${alice.card()}")
            // Without choosing one, they use Alice's.
            other.until { it.me?.relay == RELAY && it.people.size == 1 }
            alice.addPerson(other.card())
            other.listen(true)
        }
        alice.until { it.people.size == 2 }
    }

    @Test fun aliceBobAndCharlieMakeAWallet() = runBlocking {
        val alice = phone("alice").first.start("Alice")
        val (bob, bobScope) = phone("bob").let { it.first.start("Bob") to it.second }
        val (charlie, charlieScope) = phone("charlie").let { it.first.start("Charlie") to it.second }
        meet(alice, bob, charlie)
        assertEquals(3, listOf(alice, bob, charlie).map { it.screen.value.me!!.code }.toSet().size)

        alice.createWallet("Family Vault", 2, alice.screen.value.people.map { it.code })
        val invitation = bob.until { it.sessions.isNotEmpty() }.sessions.single()
        assertEquals("Family Vault", invitation.terms.walletName)
        assertEquals(CollaborationState.AWAITING_REVIEW, invitation.state)
        bob.accept(invitation.id)
        alice.until { it.sessions.single().accepted.size == 2 }

        // Bob's app is closed and opened again. His identity and his answer are still there.
        val code = bob.screen.value.me!!.code
        bobScope.coroutineContext.job.cancelAndJoin()
        val bobAgain = phone("bob").first
        val reopened = bobAgain.until { it.sessions.isNotEmpty() }
        assertEquals(code, reopened.me!!.code)
        assertEquals(CollaborationState.AWAITING_PARTICIPANTS, reopened.sessions.single().state)
        assertFalse(reopened.isListening)
        bobAgain.listen(true)

        charlie.accept(charlie.until { it.sessions.isNotEmpty() }.sessions.single().id)
        val everyone = listOf(alice, bobAgain, charlie)
        val codes = everyone.map { it.untilWallet<WalletProgress.CompareCode>(invitation.id) { code -> code.everyoneMatches }.code }
        assertEquals("$codes", 1, codes.toSet().size)
        everyone.forEach { it.confirmCode(invitation.id, codes.first()) }
        val wallets = everyone.map { it.untilWallet<WalletProgress.Made>(invitation.id) }
        assertEquals("$wallets", 1, wallets.toSet().size)
        assertTrue(wallets.first().address.startsWith("tb1p"))
        for (person in everyone) {
            val session = person.screen.value.sessions.single()
            assertEquals(CollaborationState.COMPLETED, session.state)
            assertEquals(3, session.ready.size)
            assertEquals(invitation.fingerprint, session.fingerprint)
        }
        pay(invitation.id, alice, bobAgain, wallets.first().address)
        assertTrue(charlie.screen.value.payments.getValue(invitation.id).payments.isEmpty())
        assertFalse(soroban.history.any { "Family" in it.second || wallets.first().address in it.second })

        // It is still there without listening, and goes when its owner deletes it.
        charlieScope.coroutineContext.job.cancelAndJoin()
        val charlieAgain = phone("charlie").first
        assertEquals(wallets.first(), charlieAgain.untilWallet<WalletProgress.Made>(invitation.id))
        charlieAgain.delete(invitation.id)
        charlieAgain.until { it.sessions.isEmpty() && it.page == Page.Home }
        assertTrue(File(folder, "charlie/vaults").list().orEmpty().isEmpty())
        // They may still be saving their last confirmations, and a file that is being replaced can't be read.
        scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
        val files = folder.walk().filter { it.isFile }.toList()
        assertTrue(files.size >= 6)
        assertFalse(files.any { file -> file.readBytes().decodeToString().let { "Family" in it || "Alice" in it || code in it || wallets.first().address in it } })
    }

    /** [from] proposes, [with] approves, and the Dojo is off when it should be sent. */
    private suspend fun pay(id: SessionId, from: Phone, with: Phone, address: String) {
        from.useDojo("http://example.com")
        from.until { it.problem != null }
        from.useDojo(DOJO)
        from.until { it.dojo != null }
        from.open(Page.Session(id))
        // Opening the page asks the Dojo by itself, and so finds nothing yet.
        from.until { it.payments.getValue(id).coins != null && it.looking == null }
        chain.coins[address] = 100_000
        from.lookUp(id)
        from.until { it.payments.getValue(id).coins?.spendable == 100_000L && it.looking == null }
        val signers = listOf(from, with).map { it.screen.value.me!!.code }
        from.prepare(id, Draft(SHOP, 200_000, 2, signers))
        from.until { it.problem != null }
        from.prepare(id, Draft(SHOP, 60_000, 2, signers))
        val review = from.until { it.page is Page.Review }.page as Page.Review
        assertTrue(from.screen.value.payments.getValue(id).payments.isEmpty())
        chain.isDown = true
        from.propose(id, review.offer)
        from.until { it.page is Page.Payment }
        val asked = with.until { screen -> screen.payments[id]?.payments.orEmpty().any { it.stage == PaymentStage.ASKS_ME } }.payments.getValue(id).payments.single()
        assertEquals(60_000L, asked.paid)
        with.approve(id, asked.proposal.id)
        // It tries by itself, and then on request.
        val stuck = from.until { it.problem != null && it.sending.isEmpty() }.payments.getValue(id).payments.single()
        assertEquals(PaymentStage.SIGNED, stuck.stage)
        chain.isDown = false
        from.send(id, asked.proposal.id)
        for (phone in listOf(from, with)) phone.until { it.payments.getValue(id).payments.single().stage == PaymentStage.SENT }
        assertEquals(listOf(asked.proposal.txid), chain.broadcasts)
    }

    @Test fun charlieDeclines() = runBlocking {
        val (alice, bob, charlie) = listOf("Alice", "Bob", "Charlie").map { phone(it).first.start(it) }
        meet(alice, bob, charlie)
        alice.createWallet("Family Vault", 2, alice.screen.value.people.map { it.code })
        charlie.decline(charlie.until { it.sessions.isNotEmpty() }.sessions.single().id)
        for (person in listOf(alice, bob)) {
            val session = person.until { it.sessions.singleOrNull()?.state == CollaborationState.DECLINED }.sessions.single()
            assertEquals(charlie.screen.value.me!!.code, session.endedBy!!.value)
        }
    }

    @Test fun badInputIsRefused() = runBlocking {
        val alice = phone("alice").first.start("Alice")
        val bob = phone("bob").first.start("Bob")
        val card = bob.card()
        for (text in listOf("", "hello", card.dropLast(1), card.replace("PM8T", "PM8S"), card.replace("Bob", "Bob\u202e"), alice.card())) {
            alice.addPerson(text)
            alice.until { it.problem != null }
            assertTrue(text, alice.screen.value.people.isEmpty())
            alice.open(Page.AddPerson)
        }
        alice.useRelay("http://example.com")
        alice.until { it.problem != null }
        alice.useRelay(RELAY)
        alice.until { it.me?.relay == RELAY }
        alice.addPerson(card)
        val id = alice.until { it.people.size == 1 }.people.single().code
        alice.createWallet("Vault", 2, listOf(id))
        alice.until { it.sessions.isNotEmpty() }
        // Bob would look for Alice's messages in the wrong place.
        alice.useRelay(RELAY.replace("/rpc", "/other/rpc"))
        alice.until { it.problem != null }
        assertEquals(RELAY, alice.screen.value.me!!.relay)
    }

    companion object {
        const val RELAY = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/rpc"
        const val DOJO = """{"pairing":{"type":"dojo.api","version":"1.30.0","apikey":"key1","url":"http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/test/v2"}}"""
        private const val SHOP = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"
    }
}
