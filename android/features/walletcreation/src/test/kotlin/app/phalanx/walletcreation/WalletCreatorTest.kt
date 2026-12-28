package app.phalanx.walletcreation

import app.phalanx.collaboration.CollaborationError
import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.CollaborationState.COMPLETED
import app.phalanx.collaboration.CollaborationState.FAILED
import app.phalanx.collaboration.InMemoryRelay
import app.phalanx.collaboration.InMemoryRepository
import app.phalanx.collaboration.InMemoryTransport
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportMessage
import app.phalanx.signer.Chain
import app.phalanx.signer.FakeKeys
import app.phalanx.signer.OpenVaults
import app.phalanx.signer.VaultStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

/** Real key generation between phones that share nothing but a relay. */
class WalletCreatorTest {
    private val relay = InMemoryRelay()
    private val folder = Files.createTempDirectory("phones").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)

    @After fun stop() {
        scope.cancel()
        folder.deleteRecursively()
    }

    private inner class Phone(val name: String) {
        val id = ParticipantId(name)
        val storage = InMemoryRepository()
        val store = VaultStore(folder.resolve(name), FakeKeys())
        lateinit var manager: CollaborationManager
        lateinit var creator: WalletCreator
        private var job: Job? = null

        init {
            on()
        }

        fun on() {
            manager = CollaborationManager(id, "testnet4", InMemoryTransport(id, relay), storage)
            creator = WalletCreator(manager, OpenVaults(store))
            job = scope.launch {
                launch { manager.run() }
                creator.run()
            }
        }

        suspend fun off() = job!!.cancelAndJoin()

        suspend fun until(id: SessionId, what: (CollaborationSession, WalletProgress?) -> Boolean) = withTimeout(60.seconds) {
            combine(manager.sessions, creator.wallets) { sessions, wallets -> sessions.find { it.id == id } to wallets[id] }
                .first { (session, progress) -> session != null && what(session, progress) }
        }

        suspend fun state(id: SessionId, state: CollaborationState) = until(id) { session, _ -> session.state == state }.first!!

        suspend fun code(id: SessionId) =
            until(id) { _, progress -> progress is WalletProgress.CompareCode && progress.everyoneMatches }.second as WalletProgress.CompareCode

        suspend fun made(id: SessionId) = until(id) { _, progress -> progress is WalletProgress.Made }.second as WalletProgress.Made
    }

    private fun phones(count: Int) = listOf("alice", "bob", "charlie", "dan", "eve").take(count).map(::Phone)

    private suspend fun List<Phone>.agree(threshold: Int): SessionId {
        val id = first().manager.invite("Family Vault", threshold, drop(1).map { it.id })
        drop(1).forEach {
            it.state(id, CollaborationState.AWAITING_REVIEW)
            it.manager.accept(id)
        }
        return id
    }

    private suspend fun List<Phone>.confirm(id: SessionId) {
        val codes = map { it.code(id).code }
        assertEquals("$codes", 1, codes.toSet().size)
        forEach { it.creator.confirmCode(id, codes.first()) }
    }

    @Test fun `every size ends with the same wallet on every phone`() = runBlocking {
        for ((threshold, count) in listOf(2 to 2, 2 to 3, 3 to 5)) {
            val phones = phones(count)
            val id = phones.agree(threshold)
            phones.forEach { it.code(id) }
            assertTrue("no address before the end", phones.none { it.creator.wallets.value[id] is WalletProgress.Made })
            phones.confirm(id)
            val wallets = phones.map { it.made(id) }
            assertEquals(1, wallets.toSet().size)
            assertTrue(wallets.first().address.startsWith("tb1p"))
            phones.forEach { assertEquals(count, it.state(id, COMPLETED).ready.size) }
            // The keys themselves agree too, and the storage was closed.
            phones.forEach { it.off() }
            val further = phones.map { phone -> phone.store.open(id.value).use { vault -> (0u..4u).map { vault.address(Chain.RECEIVE, it) } } }
            assertEquals(1, further.toSet().size)
            folder.listFiles()!!.forEach { it.deleteRecursively() }
        }
    }

    @Test fun `loss, repeats and a relay that comes and goes don't matter`() = runBlocking {
        val phones = phones(3)
        var number = 0
        // Loses nothing for good, because resending takes half a minute, but repeats and swaps.
        var held: InMemoryRelay.Post? = null
        relay.deliver = { post ->
            synchronized(relay) {
                number++
                val late = listOfNotNull(held)
                held = null
                if (number % 5 == 0 && phones.first().id != post.recipient) { held = post; late } else listOf(post) + late + post
            }
        }
        val id = phones.agree(2)
        phones.forEach { it.code(id) }
        relay.isDown = true
        val code = phones.first().code(id).code
        phones.forEach { it.creator.confirmCode(id, code) }
        relay.isDown = false
        assertEquals(1, phones.map { it.made(id) }.toSet().size)
    }

    @Test fun `the wallet is still there after a restart, and can be deleted`() = runBlocking {
        val phones = phones(3)
        val id = phones.agree(2)
        phones.confirm(id)
        val before = phones.map { it.made(id) }
        val bob = phones[1]
        bob.off()
        bob.on()
        assertEquals(before[1], bob.made(id))
        bob.creator.delete(id)
        withTimeout(10.seconds) { bob.manager.sessions.first { it.isEmpty() } }
        assertTrue(bob.store.names().isEmpty())
        assertNull(bob.creator.wallets.value[id])
    }

    @Test fun `a restart doesn't matter once the shares are saved`() = runBlocking {
        val phones = phones(3)
        val (alice, bob, charlie) = phones
        val id = phones.agree(2)
        phones.forEach { it.code(id) }
        relay.deliver = { if (it.sender == bob.id && it.recipient == charlie.id) emptyList() else listOf(it) }
        phones.confirm(id)
        // Alice's wallet is ready only after Charlie told her that his share is saved. He still waits for Bob.
        alice.until(id) { session, _ -> session.isReady }
        assertFalse(charlie.manager.sessions.value.single().isReady)
        charlie.off()
        charlie.on()
        relay.deliver = { listOf(it) }
        assertEquals(1, phones.map { it.made(id) }.toSet().size)
    }

    @Test fun `closing the app before the code is confirmed ends the setup for everyone`() = runBlocking {
        val phones = phones(3)
        val id = phones.agree(2)
        phones.forEach { it.code(id) }
        phones[1].off()
        phones[1].on()
        for (phone in phones) {
            assertEquals(CollaborationError.SETUP_FAILED, phone.state(id, FAILED).error)
            withTimeout(10.seconds) { while (phone.store.names().isNotEmpty()) delay(20) }
        }
        assertTrue("closed during setup" in phones[1].manager.sessions.value.single().reason!!)
    }

    @Test fun `someone who sees another code can stop it`() = runBlocking {
        val phones = phones(3)
        val id = phones.agree(2)
        val code = phones.map { it.code(id) }.first().code
        phones[0].creator.confirmCode(id, "0000 0000 0000 0000")
        assertFalse(phones[0].manager.sessions.value.single().isCodeConfirmed)
        phones[0].creator.confirmCode(id, code)
        phones[2].creator.codeIsDifferent(id)
        for (phone in phones) {
            val session = phone.state(id, FAILED)
            assertEquals(CollaborationError.DIFFERENT_CODE, session.error)
            assertEquals(phones[2].id, session.endedBy)
        }
    }

    /** Bob's app tells Alice and Charlie different keys. Neither can see that alone, but their plans differ. */
    @Test fun `telling people different keys is noticed`() = runBlocking {
        val phones = phones(3)
        val (alice, bob, charlie) = phones
        val stranger = VaultStore(folder.resolve("stranger"), FakeKeys()).create("other").use { it.status().device }
        relay.deliver = { post ->
            val text = post.message.payload.decodeToString()
            if (post.sender == bob.id && post.recipient == charlie.id && "WALLET_SETUP" in text) {
                val changed = Regex("\"device\":\"[0-9a-f]+\"").replace(text, "\"device\":\"$stranger\"")
                check(changed != text)
                val message = post.message.run { TransportMessage(id, sessionId, changed.encodeToByteArray()) }
                listOf(InMemoryRelay.Post(post.sender, post.recipient, message))
            } else {
                listOf(post)
            }
        }
        val id = phones.agree(2)
        val sessions = listOf(alice, charlie).map { it.state(id, FAILED) }
        assertTrue(sessions.all { it.error == CollaborationError.SETUP_FAILED })
        // Whoever noticed first knows why.
        val reasons = sessions.mapNotNull { it.reason }
        assertTrue("$reasons", reasons.any { "different setup" in it || "different plan" in it })
        assertTrue(phones.none { it.creator.wallets.value[id] is WalletProgress.CompareCode })
    }
}
