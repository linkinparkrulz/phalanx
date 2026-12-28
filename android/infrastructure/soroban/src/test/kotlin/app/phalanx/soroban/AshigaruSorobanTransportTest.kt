package app.phalanx.soroban

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationRepository
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.MessageId
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.ReceivedMessage
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.Snapshot
import app.phalanx.collaboration.TransportException
import app.phalanx.collaboration.TransportMessage
import app.phalanx.collaboration.TransportState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class AshigaruSorobanTransportTest {
    private val soroban = FakeSoroban()
    private val configuration = SorobanConfiguration("testnet4", pollEvery = 20.milliseconds)
    private val session = SessionId.random()

    private fun identity(number: Int) = PayNymIdentity(ByteArray(32) { number.toByte() })
    private val alice = identity(1)
    private val bob = identity(2)
    private val charlie = identity(3)

    private fun transport(who: PayNymIdentity, vararg peers: PayNymIdentity, network: SorobanConfiguration = configuration) =
        AshigaruSorobanTransport(who, soroban, network).apply { follow(mapOf(session to peers.map { it.id }.toSet())) }

    private fun message(text: String = "hello", isFirstContact: Boolean = false) =
        TransportMessage(MessageId.random(), session, text.encodeToByteArray(), isFirstContact)

    private fun next(transport: AshigaruSorobanTransport): ReceivedMessage? =
        runBlocking { withTimeoutOrNull(1.seconds) { transport.receive().first() } }

    /** What [sender] would post, as a board and a note. Nothing stays on the relay. */
    private fun note(sender: PayNymIdentity, recipient: PayNymIdentity, isFirstContact: Boolean = false, network: SorobanConfiguration = configuration) = runBlocking {
        transport(sender, network = network).send(recipient.id, message(isFirstContact = isFirstContact))
        soroban.history.last().also { soroban.boards.getValue(it.first).clear() }
    }

    /** Whether [reader], in a session with [peers], takes [note] from [board]. */
    private fun takes(board: String, note: String, reader: PayNymIdentity, vararg peers: PayNymIdentity): Boolean {
        soroban.boards.values.forEach { it.clear() }
        soroban.boards.getOrPut(board) { LinkedHashSet() }.add(note)
        return next(transport(reader, *peers)) != null
    }

    @Test fun `messages arrive with their sender proven, and are then deleted`() = runBlocking {
        for (isFirstContact in listOf(true, false)) {
            val sent = message("hello", isFirstContact)
            transport(alice).send(bob.id, sent)
            transport(charlie).send(bob.id, message("hi", isFirstContact))
            val got = mutableListOf<ReceivedMessage>()
            val job = launch(Dispatchers.Default) { transport(bob, alice, charlie).receive().collect { synchronized(got) { got += it } } }
            withTimeout(10.seconds) { while (soroban.boards.values.any { it.isNotEmpty() }) kotlinx.coroutines.delay(10) }
            job.cancel()
            val (first, second) = got
            assertEquals(alice.id, first.authenticatedSender)
            assertEquals(sent.id, first.message.id)
            assertEquals(session, first.message.sessionId)
            assertArrayEquals("hello".encodeToByteArray(), first.message.payload)
            assertEquals(charlie.id, second.authenticatedSender)
        }
    }

    @Test fun `the relay sees no contents, and no names on a session's boards`() = runBlocking {
        transport(alice).send(bob.id, message("Family Vault", isFirstContact = true))
        transport(alice).send(bob.id, message("Family Vault"))
        val (invitation, later) = soroban.history
        // The same as Ashigaru: the sender of a first message is readable.
        assertTrue(alice.id.value in invitation.second)
        assertFalse(listOf(alice.id.value, bob.id.value, session.value).any { it in later.second || it in later.first })
        assertFalse(soroban.history.any { "Family" in it.second || bob.id.value in it.second || session.value in it.second })
        assertTrue(soroban.history.all { it.first.matches(Regex("[0-9a-f]{64}")) })
    }

    @Test fun `a note that isn't what it seems is ignored`() {
        val (toBob, note) = note(alice, bob)
        val (toAlice, _) = note(bob, alice)
        val (inbox, invitation) = note(alice, bob, isFirstContact = true)
        assertTrue(takes(toBob, note, bob, alice))
        assertTrue(takes(inbox, invitation, bob, alice))

        // The key is the same in both directions, so this decrypts. Only the names inside give it away.
        assertFalse("my own message, returned to me", takes(toAlice, note, alice, bob))
        val middle = note.length / 2
        assertFalse("altered", takes(toBob, note.replaceRange(middle, middle + 1, if (note[middle] == '1') "2" else "1"), bob, alice))
        assertFalse("junk", takes(toBob, "x", bob, alice))
        assertFalse("from someone who isn't in the session", takes(toBob, note, bob, charlie))
        assertFalse("meant for someone else", takes(toBob, note(alice, charlie).second, bob, alice))
        assertFalse("a session's message as an invitation", takes(inbox, note, bob, alice))
        assertFalse("an invitation as a session's message", takes(toBob, invitation, bob, alice))
        assertFalse("under another name", takes(inbox, invitation.replace(alice.id.value, charlie.id.value), bob, alice))
        val other = note(alice, bob, isFirstContact = true, SorobanConfiguration("mainnet"))
        assertFalse("another network", takes(other.first, other.second, bob, alice))
    }

    @Test fun `a message that couldn't be handled stays`() = runBlocking {
        transport(alice).send(bob.id, message())
        val result = runCatching { transport(bob, alice).receive().collect { throw java.io.IOException("disk full") } }
        assertTrue(result.isFailure)
        assertEquals("hello", next(transport(bob, alice))!!.message.payload.decodeToString())
    }

    @Test fun `the connection's state is visible`() = runBlocking {
        val transport = transport(alice, bob)
        assertEquals(TransportState.DISCONNECTED, transport.connectionState.value)
        transport.connect()
        assertEquals(TransportState.CONNECTED, transport.connectionState.value)
        soroban.isDown = true
        assertTrue(runCatching { transport.send(bob.id, message()) }.exceptionOrNull() is TransportException)
        assertEquals(TransportState.DEGRADED, transport.connectionState.value)
        val job = launch(Dispatchers.Default) { transport.receive().collect {} }
        withTimeout(5.seconds) { transport.connectionState.first { it == TransportState.ERROR } }
        soroban.isDown = false
        withTimeout(5.seconds) { transport.connectionState.first { it == TransportState.CONNECTED } }
        job.cancel()
    }

    @Test fun `payment codes are checked`() {
        assertTrue(PayNymIdentity.isPaymentCode(alice.id.value))
        assertEquals(alice.id, identity(1).id)
        val last = alice.id.value.last()
        for (bad in listOf("", "PM8T", alice.id.value.dropLast(1) + if (last == '2') '3' else '2', " " + alice.id.value)) {
            assertFalse(PayNymIdentity.isPaymentCode(bad))
        }
    }

    @Test fun `alice, bob and charlie agree on a wallet`() = runBlocking {
        val managers = listOf(alice, bob, charlie).associateWith { person ->
            val storage = object : CollaborationRepository {
                @Volatile var saved = Snapshot()
                override suspend fun load() = saved
                override suspend fun save(snapshot: Snapshot) { saved = snapshot }
            }
            CollaborationManager(person.id, "testnet4", AshigaruSorobanTransport(person, soroban, configuration), storage)
        }
        managers.values.forEach { launch(Dispatchers.Default) { it.run() } }
        val id = managers.getValue(alice).invite("Family Vault", 2, listOf(bob.id, charlie.id))
        withTimeout(30.seconds) {
            for (person in listOf(bob, charlie)) managers.getValue(person).run {
                sessions.first { it.isNotEmpty() }
                accept(id)
            }
            for (manager in managers.values) manager.sessions.first { it.single().state == CollaborationState.IN_PROGRESS }
        }
        coroutineContext.cancelChildren()
    }
}
