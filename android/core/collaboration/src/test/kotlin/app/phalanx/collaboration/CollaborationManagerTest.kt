package app.phalanx.collaboration

import app.phalanx.collaboration.CollaborationState.AWAITING_PARTICIPANTS
import app.phalanx.collaboration.CollaborationState.AWAITING_REVIEW
import app.phalanx.collaboration.CollaborationState.CANCELLED
import app.phalanx.collaboration.CollaborationState.COMPLETED
import app.phalanx.collaboration.CollaborationState.DECLINED
import app.phalanx.collaboration.CollaborationState.EXPIRED
import app.phalanx.collaboration.CollaborationState.FAILED
import app.phalanx.collaboration.CollaborationState.INVITING
import app.phalanx.collaboration.CollaborationState.IN_PROGRESS
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class CollaborationManagerTest {
    private val relay = InMemoryRelay()

    /** One phone. It can be switched off and on again, keeping only what it saved. */
    private inner class Phone(val scope: TestScope, name: String, val connect: () -> InMemoryTransport = { InMemoryTransport(ParticipantId(name), relay) }) {
        val id = ParticipantId(name)
        val storage = InMemoryRepository()
        lateinit var transport: InMemoryTransport
        lateinit var manager: CollaborationManager
        private var job: Job? = null

        /** What this phone finds as the wallet's hash. Null if it doesn't make one. */
        var wallet: String? = "wallet"
        val taken = mutableMapOf<ParticipantId, List<String>>()

        init {
            on()
        }

        fun on() {
            transport = connect()
            manager = CollaborationManager(id, "testnet4", transport, storage) { START + scope.currentTime }
            job = scope.backgroundScope.launch {
                launch { manager.run() }
                manager.sessions.collect { sessions -> sessions.forEach { makeWallet(it.id) } }
            }
        }

        /** Stands in for the wallet library: everyone sends everyone one letter, and is done once all have arrived. */
        private suspend fun makeWallet(id: SessionId) {
            val session = session(id)?.takeIf { it.state == IN_PROGRESS && wallet != null } ?: return
            manager.offerDevice(id, "key of ${this.id.value}")
            if (session.devices.size < session.terms.participants.size) return
            for (letter in session.letters) taken[letter.from] = taken[letter.from].orEmpty() + String(Base64.getDecoder().decode(letter.content))
            val isFirst = !session.isCodeConfirmed
            val letters = if (isFirst) session.others.associateWith { "to ${it.value}".encodeToByteArray() } else emptyMap()
            if (isFirst || session.letters.isNotEmpty()) manager.exchange(id, session.letters.map { it.id }.toSet(), letters)
            manager.confirmCode(id)
            if (taken.keys.containsAll(session.others)) manager.walletReady(id, wallet!!)
        }

        fun off() = job!!.cancel()

        fun session(id: SessionId) = manager.sessions.value.find { it.id == id }
        fun state(id: SessionId) = session(id)?.state
    }

    private class People(val alice: Phone, val bob: Phone, val charlie: Phone) {
        val all = listOf(alice, bob, charlie)
        fun states(id: SessionId) = all.map { it.state(id) }
    }

    private inner class Phones(val scope: TestScope) {
        fun three() = People(Phone(scope, "alice"), Phone(scope, "bob"), Phone(scope, "charlie"))
    }

    private fun test(action: suspend TestScope.(People) -> Unit) = runTest { action(Phones(this).three()) }

    private fun TestScope.pass(time: Duration = 2.seconds) = advanceTimeBy(time)

    private suspend fun People.invite(lifetime: Duration = 30.minutes) =
        alice.manager.invite("Family Vault", 2, listOf(bob.id, charlie.id), lifetime)

    private fun type(post: InMemoryRelay.Post) = Envelope.decode(post.message.payload)!!.type

    @Test fun `everyone accepts, and everyone ends up with the same wallet`() = test { people ->
        val id = people.invite()
        assertEquals(INVITING, people.alice.state(id))
        pass()
        assertEquals(listOf(AWAITING_PARTICIPANTS, AWAITING_REVIEW, AWAITING_REVIEW), people.states(id))
        val offer = people.bob.session(id)!!
        assertEquals("Family Vault", offer.terms.walletName)
        assertEquals(people.alice.id, offer.initiator)

        people.bob.manager.accept(id)
        pass()
        assertEquals(setOf(people.alice.id, people.bob.id), people.alice.session(id)!!.accepted)
        assertEquals(listOf(AWAITING_PARTICIPANTS, AWAITING_PARTICIPANTS, AWAITING_REVIEW), people.states(id))

        people.charlie.manager.accept(id)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
        assertEquals(people.all.map { it.id }.toSet(), people.alice.session(id)!!.ready)
        val sent = relay.posts.value.size
        pass(10.minutes)
        assertEquals("nothing is left to send", sent, relay.posts.value.size)
        assertTrue(people.all.all { it.storage.saved.outbox.isEmpty() })
    }

    @Test fun `someone who is offline can join later, until the invitation expires`() = test { people ->
        people.charlie.off()
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        pass(20.minutes)
        assertEquals(AWAITING_PARTICIPANTS, people.alice.state(id))
        people.charlie.on()
        pass()
        people.charlie.manager.accept(id)
        pass(2.minutes)
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
    }

    /** A relay forgets a message within minutes, so only what is sent again can reach a phone that was closed for longer. */
    @Test fun `a phone that was closed catches up once it is open, although the relay has forgotten everything`() = test { people ->
        var isCharlieOpen = false
        relay.deliver = { if (it.recipient == people.charlie.id && !isCharlieOpen) emptyList() else listOf(it) }
        people.charlie.off()
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        pass(20.minutes)
        isCharlieOpen = true
        people.charlie.on()
        pass(91.seconds)
        assertEquals(AWAITING_REVIEW, people.charlie.state(id))
        people.charlie.manager.accept(id)
        pass(91.seconds)
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
    }

    @Test fun `it expires for everyone if someone never answers`() = test { people ->
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        pass(31.minutes)
        assertEquals(listOf(EXPIRED, EXPIRED, EXPIRED), people.states(id))
        val sent = relay.posts.value.size
        people.charlie.manager.accept(id)
        pass(5.minutes)
        assertEquals(EXPIRED, people.charlie.state(id))
        assertEquals(sent, relay.posts.value.size)
        assertTrue(people.alice.transport.followed.isEmpty())
    }

    @Test fun `one person declining ends it for everyone`() = test { people ->
        val id = people.invite()
        pass()
        people.charlie.manager.accept(id)
        people.bob.manager.decline(id)
        pass()
        assertEquals(listOf(DECLINED, DECLINED, DECLINED), people.states(id))
        assertTrue(people.all.all { it.session(id)!!.endedBy == people.bob.id })
        people.bob.manager.accept(id)
        assertEquals(DECLINED, people.bob.state(id))
    }

    @Test fun `cancelling ends it for everyone, but not once this phone's wallet is ready`() = test { people ->
        val id = people.invite()
        pass()
        people.alice.manager.cancel(id)
        pass()
        assertEquals(listOf(CANCELLED, CANCELLED, CANCELLED), people.states(id))

        people.bob.wallet = null
        val third = people.invite()
        pass()
        people.bob.manager.accept(third)
        people.charlie.manager.accept(third)
        pass()
        assertEquals(listOf(IN_PROGRESS, IN_PROGRESS, IN_PROGRESS), people.states(third))
        people.bob.manager.cancel(third)
        pass()
        assertEquals(listOf(CANCELLED, CANCELLED, CANCELLED), people.states(third))
        people.bob.wallet = "wallet"

        val second = people.invite()
        pass()
        people.bob.manager.accept(second)
        people.charlie.manager.accept(second)
        pass()
        people.alice.manager.cancel(second)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(second))
    }

    @Test fun `a repeated message is acted on once and confirmed again`() = test { people ->
        relay.deliver = { listOf(it, it, it) }
        val id = people.invite()
        pass()
        people.bob.manager.decline(id)
        pass()
        assertEquals(DECLINED, people.alice.state(id))
        people.bob.manager.dismiss(id)
        relay.posts.value.filter { type(it) == CollaborationMessageType.INVITATION }.forEach(relay::put)
        pass()
        assertNull("a late copy doesn't bring it back", people.bob.session(id))
        assertEquals(1, people.alice.manager.sessions.value.size)
    }

    @Test fun `it works with loss, repeats and any order`() {
        for (seed in 1..25) runTest {
            val random = Random(seed)
            val late = mutableListOf<InMemoryRelay.Post>()
            relay.deliver = { post ->
                if (random.nextInt(3) == 0) late += post
                val now = when (random.nextInt(4)) { 0 -> emptyList(); 1 -> listOf(post, post); else -> listOf(post) }
                val overdue = late.filter { random.nextInt(4) == 0 }
                late -= overdue.toSet()
                (now + overdue).shuffled(random)
            }
            val people = Phones(this).three()
            val id = people.invite()
            repeat(30) {
                pass(20.seconds)
                for (phone in listOf(people.bob, people.charlie)) if (random.nextInt(3) == 0) phone.manager.accept(id)
            }
            pass(10.minutes)
            assertEquals("seed $seed", listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
        }
    }

    @Test fun `it carries on after every phone restarts at every step`() = test { people ->
        fun restart() = people.all.forEach { it.off(); it.on() }
        val id = people.invite()
        restart(); pass(2.minutes); restart()
        pass()
        people.bob.manager.accept(id)
        restart(); pass(2.minutes); restart()
        pass()
        people.charlie.manager.accept(id)
        restart(); pass(2.minutes)
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
    }

    @Test fun `it waits while the relay is down`() = test { people ->
        relay.isDown = true
        val id = people.invite()
        pass(5.minutes)
        assertEquals("the invitations aren't out", INVITING, people.alice.state(id))
        relay.isDown = false
        pass(15.seconds)
        assertEquals(listOf(AWAITING_PARTICIPANTS, AWAITING_REVIEW, AWAITING_REVIEW), people.states(id))
    }

    /** Alice's app has been changed to show Charlie another threshold. */
    @Test fun `showing people different terms is noticed`() = test { people ->
        relay.deliver = { post ->
            val envelope = Envelope.decode(post.message.payload)!!
            if (envelope.type == CollaborationMessageType.INVITATION && post.recipient == people.charlie.id) {
                val other = envelope.read<WalletTerms>()!!.copy(walletName = "Other Vault")
                val payload = Envelope.of(CollaborationMessageType.INVITATION, "testnet4", other).encode()
                listOf(InMemoryRelay.Post(post.sender, post.recipient, TransportMessage(post.message.id, post.message.sessionId, payload, true)))
            } else {
                listOf(post)
            }
        }
        val id = people.invite()
        pass()
        people.charlie.manager.accept(id)
        pass()
        assertEquals(listOf(FAILED, FAILED, FAILED), people.states(id))
        assertEquals(CollaborationError.INCONSISTENT_TERMS, people.bob.session(id)!!.error)
    }

    @Test fun `different wallets, codes or keys end it for everyone`() {
        fun fails(error: CollaborationError, change: suspend TestScope.(People, SessionId) -> Unit) = test { people ->
            people.charlie.wallet = null
            val id = people.invite()
            pass()
            people.bob.manager.accept(id)
            people.charlie.manager.accept(id)
            pass()
            people.charlie.manager.offerDevice(id, "key of charlie")
            pass()
            assertEquals(listOf(IN_PROGRESS, IN_PROGRESS, IN_PROGRESS), people.states(id))
            change(people, id)
            pass()
            assertEquals(listOf(FAILED, FAILED, FAILED), people.states(id))
            assertTrue(people.all.all { it.session(id)!!.error == error })
        }
        fails(CollaborationError.DIFFERENT_WALLET) { people, id ->
            people.charlie.manager.exchange(id, emptySet(), listOf(people.alice, people.bob).associate { it.id to ByteArray(1) })
            pass()
            assertTrue(people.alice.session(id)!!.isReady)
            people.charlie.manager.walletReady(id, "another")
        }
        fails(CollaborationError.DIFFERENT_CODE) { people, id -> people.charlie.manager.fail(id, CollaborationError.DIFFERENT_CODE) }
        fails(CollaborationError.INCONSISTENT_KEYS) { people, id ->
            val body = Setup(people.alice.session(id)!!.fingerprint, "another key")
            val payload = Envelope.of(CollaborationMessageType.WALLET_SETUP, "testnet4", body).encode()
            for (other in listOf(people.alice, people.bob)) {
                relay.put(InMemoryRelay.Post(people.charlie.id, other.id, TransportMessage(MessageId.random(), id, payload)))
            }
            pass()
        }
    }

    @Test fun `a newer letter replaces one that hasn't arrived, and each is taken in order`() = test { people ->
        people.all.forEach { it.wallet = null }
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        pass()
        people.all.forEach { it.manager.offerDevice(id, it.id.value) }
        pass()
        suspend fun write(text: String) = people.alice.manager.exchange(id, emptySet(), mapOf(people.bob.id to text.encodeToByteArray()))
        write("one")
        pass()
        relay.isDown = true
        write("two")
        write("two, three")
        assertEquals(1, people.alice.storage.saved.outbox.size)
        relay.isDown = false
        pass(1.minutes)
        val letters = people.bob.session(id)!!.letters
        assertEquals(listOf("one", "two, three"), letters.map { String(Base64.getDecoder().decode(it.content)) })
        people.bob.manager.exchange(id, setOf(letters.first().id), emptyMap())
        assertEquals(letters.drop(1), people.bob.session(id)!!.letters)
    }

    @Test fun `someone who only misses the last message still finishes days later`() = test { people ->
        // Charlie's app stops before Bob's word that his wallet is ready arrives.
        relay.deliver = { if (it.recipient == people.charlie.id && it.sender == people.bob.id && type(it) == CollaborationMessageType.WALLET_READY) emptyList() else listOf(it) }
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, IN_PROGRESS), people.states(id))
        people.charlie.off()
        pass((3 * 24 * 60).minutes)
        relay.deliver = { listOf(it) }
        people.charlie.on()
        pass(2.minutes)
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
        pass((3 * 24 * 60).minutes)
        assertTrue("payments need it", people.all.all { id in it.transport.followed })
        people.all.forEach { it.manager.dismiss(id) }
        pass()
        assertTrue(people.all.all { it.transport.followed.isEmpty() })
    }

    @Test fun `a phone that disappears after the code ends it a day later, and nobody has a wallet`() = test { people ->
        people.charlie.wallet = null
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        people.charlie.manager.confirmCode(id)
        pass()
        people.charlie.manager.offerDevice(id, "key")
        pass(40.minutes)
        assertEquals("the invitation's time is over", IN_PROGRESS, people.alice.state(id))
        pass((25 * 60).minutes)
        assertEquals(listOf(EXPIRED, EXPIRED), listOf(people.alice, people.bob).map { it.state(id) })
    }

    private suspend fun TestScope.finished(people: People): SessionId {
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
        return id
    }

    @Test fun `a finished wallet carries letters about payments, also much later`() = test { people ->
        val id = finished(people)
        // What the previous version of the app left behind.
        people.all.forEach { it.off() }
        pass((40 * 24 * 60).minutes)
        people.all.forEach { phone ->
            val old = Json.encodeToString(Snapshot.serializer(), phone.storage.saved.copy(seen = emptyMap()))
            assertFalse("not saved while it is empty, so older snapshots are the same", "broadcasts" in old)
            phone.storage.saved = Json.decodeFromString(Snapshot.serializer(), old)
            phone.on()
        }
        pass()
        relay.isDown = true
        for (text in listOf("one", "one, two")) people.alice.manager.exchange(id, emptySet(), mapOf(people.bob.id to text.encodeToByteArray()))
        relay.isDown = false
        pass(1.minutes)
        val letter = people.bob.session(id)!!.letters.last()
        assertEquals("one, two", String(Base64.getDecoder().decode(letter.content)))
        people.bob.manager.exchange(id, people.bob.session(id)!!.letters.map { it.id }.toSet(), emptyMap())
        assertTrue(people.bob.session(id)!!.letters.isEmpty())

        val txid = "ab".repeat(32)
        people.alice.manager.announce(id, txid)
        people.alice.manager.announce(id, txid)
        pass()
        assertTrue(people.all.all { it.session(id)!!.broadcasts == mapOf(txid to people.alice.id) })
        assertTrue(people.all.all { it.storage.saved.outbox.isEmpty() })
    }

    @Test fun `payments wait for a phone that isn't done yet, and nobody else gets a word in`() = test { people ->
        relay.deliver = { if (it.recipient == people.charlie.id && type(it) == CollaborationMessageType.WALLET_READY) emptyList() else listOf(it) }
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, IN_PROGRESS), people.states(id))
        val before = people.charlie.session(id)!!.letters.size
        people.alice.manager.exchange(id, emptySet(), mapOf(people.charlie.id to ByteArray(9)))
        pass()
        assertEquals(before, people.charlie.session(id)!!.letters.size)
        relay.deliver = { listOf(it) }
        pass(4.minutes)
        assertEquals(COMPLETED, people.charlie.state(id))
        assertEquals(before + 1, people.charlie.session(id)!!.letters.size)

        fun forge(sender: ParticipantId, body: Broadcast) = relay.put(
            InMemoryRelay.Post(sender, people.bob.id, TransportMessage(MessageId.random(), id, Envelope.of(CollaborationMessageType.TRANSACTION_BROADCAST, "testnet4", body).encode())),
        )
        val print = people.bob.session(id)!!.fingerprint
        forge(ParticipantId("mallory"), Broadcast(print, "ab".repeat(32)))
        forge(people.alice.id, Broadcast("other", "ab".repeat(32)))
        forge(people.alice.id, Broadcast(print, "not an ID"))
        pass()
        assertTrue(people.bob.session(id)!!.broadcasts.isEmpty())
    }

    /** Bob's new phone knows only what a backup holds, and one of Bob's last messages was never sent. */
    @Test fun `someone comes back on a new phone, and each of the others accepts it`() = test { people ->
        relay.deliver = { if (it.sender == people.bob.id && it.recipient == people.charlie.id && type(it) == CollaborationMessageType.WALLET_READY) emptyList() else listOf(it) }
        val id = people.invite()
        pass()
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        pass()
        val old = people.bob.session(id)!!
        assertEquals(IN_PROGRESS, people.charlie.state(id))
        people.bob.off()
        relay.deliver = { listOf(it) }
        val backup = RestoredWallet(id, old.terms, old.devices + (people.bob.id to "new key"), "wallet")
        people.bob.storage.saved = Snapshot.restored(listOf(backup), people.bob.id, START + currentTime)
        people.bob.on()
        pass(4.minutes)
        assertEquals("Charlie's phone was still waiting for the old one", COMPLETED, people.charlie.state(id))
        for (other in listOf(people.alice, people.charlie)) {
            assertEquals(mapOf(people.bob.id to "new key"), other.session(id)!!.newPhones)
            assertEquals("key of bob", other.session(id)!!.devices[people.bob.id])
        }
        assertEquals(setOf(people.alice.id, people.charlie.id), people.bob.session(id)!!.awaiting)

        people.alice.manager.acceptPhone(id, people.bob.id, "another key")
        pass()
        assertEquals(setOf(people.alice.id, people.charlie.id), people.bob.session(id)!!.awaiting)
        people.alice.manager.acceptPhone(id, people.bob.id, "new key")
        pass()
        assertEquals("new key", people.alice.session(id)!!.devices[people.bob.id])
        assertFalse(people.alice.session(id)!!.isApart(people.bob.id))
        assertEquals(setOf(people.charlie.id), people.bob.session(id)!!.awaiting)
        people.alice.manager.exchange(id, emptySet(), mapOf(people.bob.id to ByteArray(3)))
        pass()
        assertEquals(1, people.bob.session(id)!!.letters.size)

        // Alice loses hers too. Bob's phone and hers then have to accept each other, because the backup is older than Bob's new phone.
        people.alice.off()
        val alices = RestoredWallet(id, old.terms, old.devices + (people.alice.id to "newer key"), "wallet")
        people.alice.storage.saved = Snapshot.restored(listOf(alices), people.alice.id, START + currentTime)
        people.alice.on()
        pass(2.minutes)
        assertFalse("Bob's phone never said that it was new", people.alice.session(id)!!.newPhones.isNotEmpty())
        people.bob.manager.acceptPhone(id, people.alice.id, "newer key")
        pass()
        assertEquals(mapOf(people.bob.id to "new key"), people.alice.session(id)!!.newPhones)
        assertFalse(people.bob.id in people.alice.session(id)!!.awaiting)
        people.alice.manager.acceptPhone(id, people.bob.id, "new key")
        pass(2.minutes)
        assertFalse(people.alice.session(id)!!.isApart(people.bob.id) || people.bob.session(id)!!.isApart(people.alice.id))
        assertEquals(setOf(people.charlie.id), people.alice.session(id)!!.awaiting)
    }

    /** Everyone looks for invitations somewhere else. */
    @Test fun `a wallet's messages go through the relay that its invitation names, until everyone moves`() = runTest {
        val relays = listOf("a", "b", "c", "d").map(::InMemoryRelay)
        val (a, b, c, d) = relays
        fun transport(name: String, first: InMemoryRelay) = InMemoryTransport(ParticipantId(name), first, *(relays - first).toTypedArray())
        val people = People(Phone(this, "alice", { transport("alice", a) }), Phone(this, "bob", { transport("bob", b) }), Phone(this, "charlie", { transport("charlie", c) }))
        val id = people.alice.manager.invite("Family Vault", 2, listOf(people.bob.id, people.charlie.id), relay = "a", inboxes = mapOf(people.bob.id to "b", people.charlie.id to "c"))
        pass()
        assertEquals(listOf("a", "a", "a"), people.all.map { it.session(id)!!.terms.relay })
        people.bob.manager.accept(id)
        people.charlie.manager.accept(id)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
        assertTrue((b.posts.value + c.posts.value).all { type(it) == CollaborationMessageType.INVITATION })

        suspend fun letters(text: String): Int {
            people.alice.manager.exchange(id, emptySet(), mapOf(people.bob.id to text.encodeToByteArray()))
            pass(2.minutes)
            return people.bob.session(id)!!.letters.size
        }
        people.alice.manager.move(id, "nowhere")
        assertEquals("a", people.alice.session(id)!!.terms.relay)
        val before = letters("one")
        people.alice.manager.move(id, "d")
        assertEquals("Bob still looks at the old one", before, letters("two"))
        people.bob.manager.move(id, "d")
        pass(2.minutes)
        assertEquals(before + 1, people.bob.session(id)!!.letters.size)
        assertTrue(people.alice.storage.saved.outbox.isEmpty())
        assertTrue(d.posts.value.isNotEmpty())
    }

    @Test fun `someone whose relay isn't known finds the invitation at one of many, once`() = runTest {
        val relays = listOf("a", "b", "c").map(::InMemoryRelay)
        val (a, b, c) = relays
        fun transport(name: String, first: InMemoryRelay) = InMemoryTransport(ParticipantId(name), first, *(relays - first).toTypedArray())
        val people = People(Phone(this, "alice", { transport("alice", a) }), Phone(this, "bob", { transport("bob", b) }), Phone(this, "charlie", { transport("charlie", a) }))
        val (alice, bob) = people.all
        val id = alice.manager.invite("Family Vault", 2, listOf(bob.id, people.charlie.id), relay = "a")
        pass()
        assertEquals(listOf(bob.id), alice.session(id)!!.unreached)
        assertNull(bob.session(id))
        // One that doesn't answer keeps nobody waiting.
        c.isDown = true
        repeat(2) { alice.manager.leaveAt(id, bob.id, listOf("a", "b", "c", "nowhere")) }
        assertEquals(3, alice.storage.saved.outbox.count { it.type == CollaborationMessageType.INVITATION })
        pass()
        assertEquals(emptyList<ParticipantId>(), alice.session(id)!!.unreached)
        assertEquals(AWAITING_REVIEW, bob.state(id))
        assertEquals(1, b.posts.value.size)
        assertTrue("it is no longer sent anywhere", alice.storage.saved.outbox.isEmpty())
        // Too late to matter.
        alice.manager.leaveAt(id, bob.id, listOf("c"))
        assertTrue(alice.storage.saved.outbox.isEmpty())
        people.all.drop(1).forEach { it.manager.accept(id) }
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(id))
        assertEquals("the wallet stays at its own", 1, b.posts.value.size)
    }

    @Test fun `sessions saved without a relay stay at the one that was used then`() = test { people ->
        val id = finished(people)
        assertFalse("not saved while it is empty, so older snapshots are the same", "relay" in Json.encodeToString(Snapshot.serializer(), people.bob.storage.saved))
        val print = people.bob.session(id)!!.fingerprint
        people.bob.manager.open("old")
        people.bob.manager.open("new")
        assertEquals("old", people.bob.storage.saved.sessions.single().terms.relay)
        assertEquals("others can't tell", print, people.bob.session(id)!!.fingerprint)
    }

    @Test fun `an invitation without a relay means the one where it was left, and one with nonsense is ignored`() = runTest {
        val home = InMemoryRelay("home")
        val bob = Phone(this, "bob", { InMemoryTransport(ParticipantId("bob"), home) })
        fun invite(relay: String?) {
            val terms = WalletTerms("Vault", 2, listOf("alice", "bob").map(::ParticipantId), "testnet4", START, START + 60_000, relay)
            val payload = Envelope.of(CollaborationMessageType.INVITATION, "testnet4", terms).encode()
            home.put(InMemoryRelay.Post(ParticipantId("alice"), bob.id, TransportMessage(MessageId.random(), SessionId.random(), payload, true)))
        }
        invite("nonsense")
        pass()
        assertTrue(bob.manager.sessions.value.isEmpty())
        invite(null)
        pass()
        assertEquals("home", bob.manager.sessions.value.single().terms.relay)
    }

    @Test fun `two sessions at once stay apart`() = test { people ->
        val first = people.invite()
        val second = people.bob.manager.invite("Holiday", 3, listOf(people.alice, people.charlie).map { it.id }.plus(listOf(ParticipantId("dan"), ParticipantId("eve"))))
        pass()
        people.charlie.manager.decline(second)
        people.charlie.manager.accept(first)
        people.bob.manager.accept(first)
        pass()
        assertEquals(listOf(COMPLETED, COMPLETED, COMPLETED), people.states(first))
        assertEquals(listOf(DECLINED, DECLINED, DECLINED), people.states(second))
    }

    @Test fun `messages from outsiders and other networks are ignored`() = test { people ->
        val mallory = ParticipantId("mallory")
        val id = people.invite()
        pass()
        val before = people.states(id)
        val terms = people.alice.session(id)!!.terms
        fun forge(sender: ParticipantId, type: CollaborationMessageType, network: String = "testnet4", session: SessionId = id, body: WalletTerms = terms) = relay.put(
            InMemoryRelay.Post(sender, people.bob.id, TransportMessage(MessageId.random(), session, Envelope.of(type, network, body).encode())),
        )
        forge(mallory, CollaborationMessageType.SESSION_CANCELLED)
        forge(people.alice.id, CollaborationMessageType.SESSION_CANCELLED, network = "mainnet")
        relay.put(InMemoryRelay.Post(people.alice.id, people.bob.id, TransportMessage(MessageId.random(), id, "nonsense".encodeToByteArray())))
        // An invitation has to come from the person it names first, include me, be of a planned size, and be current.
        val bad = listOf(
            terms.copy(participants = terms.participants.drop(1) + mallory),
            terms.copy(participants = listOf(mallory, people.alice.id, people.charlie.id)),
            terms.copy(threshold = 1),
            terms.copy(participants = listOf(mallory, people.bob.id, people.bob.id)),
            terms.copy(participants = listOf(mallory, people.bob.id), walletName = "Family\u202EVault"),
            terms.copy(participants = listOf(mallory, people.bob.id), network = "mainnet"),
            terms.copy(participants = listOf(mallory, people.bob.id), expiresAt = START),
            terms.copy(participants = listOf(mallory, people.bob.id), expiresAt = Long.MAX_VALUE),
        )
        for (body in bad) forge(mallory, CollaborationMessageType.INVITATION, session = SessionId.random(), body = body)
        pass()
        assertEquals(before, people.states(id))
        assertEquals(1, people.bob.manager.sessions.value.size)
        forge(mallory, CollaborationMessageType.INVITATION, session = SessionId.random(), body = terms.copy(participants = listOf(mallory, people.bob.id)))
        pass()
        assertEquals("a sound one arrives", 2, people.bob.manager.sessions.value.size)
    }

    @Test fun `nothing is shown or sent that couldn't be saved`() = test { people ->
        pass()
        people.alice.storage.isFull = true
        assertNotNull(runCatching { people.invite() }.exceptionOrNull())
        pass(1.minutes)
        assertTrue(people.alice.manager.sessions.value.isEmpty())
        assertTrue(relay.posts.value.isEmpty())
        people.alice.storage.isFull = false
        val id = people.invite()
        people.bob.storage.isFull = true
        pass()
        assertNull(people.bob.state(id))
        people.bob.storage.isFull = false
        pass(2.minutes)
        assertEquals("the invitation is sent again", AWAITING_REVIEW, people.bob.state(id))
    }

    @Test fun `terms can't be confused with other terms`() {
        val session = SessionId.random()
        val terms = WalletTerms("Vault", 2, listOf("a", "bc").map(::ParticipantId), "testnet4", 1, 2)
        val prints = listOf(
            terms, terms.copy(participants = listOf("ab", "c").map(::ParticipantId)), terms.copy(participants = terms.participants.reversed()),
            terms.copy(threshold = 3), terms.copy(network = "mainnet"), terms.copy(expiresAt = 3), terms.copy(walletName = "Vault "),
        ).map { it.fingerprint(session) } + terms.fingerprint(SessionId.random())
        assertEquals(prints.size, prints.toSet().size)
        assertEquals(terms.fingerprint(session), terms.copy().fingerprint(session))
        assertFalse(WalletTerms.isNameValid(" x"))
        assertThrows(IllegalArgumentException::class.java) { runTest { Phones(this).three().run { alice.manager.invite("x", 1, listOf(bob.id)) } } }
    }

    private companion object {
        const val START = 1_800_000_000_000
    }
}
