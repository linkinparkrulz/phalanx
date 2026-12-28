package app.phalanx.collaboration

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

/**
 * Carries messages inside one test, without encryption or any guarantee. [deliver] decides what arrives: the message,
 * several copies of it, something else, or nothing.
 */
class InMemoryRelay(val address: String? = null) {
    class Post(val sender: ParticipantId, val recipient: ParticipantId, val message: TransportMessage)

    private val inboxes = ConcurrentHashMap<ParticipantId, Channel<ReceivedMessage>>()
    val posts = MutableStateFlow<List<Post>>(emptyList())

    @Volatile var isDown = false

    @Volatile var deliver: (Post) -> List<Post> = { listOf(it) }

    internal fun inbox(person: ParticipantId) = inboxes.computeIfAbsent(person) { Channel(Channel.UNLIMITED) }

    internal fun post(post: Post) {
        if (isDown) throw TransportException("The relay is down")
        posts.value += post
        deliver(post).forEach(::put)
    }

    /** Delivers directly, whatever [deliver] says. */
    fun put(post: Post) {
        val message = post.message.run { TransportMessage(id, sessionId, payload.copyOf(), isFirstContact) }
        inbox(post.recipient).trySend(ReceivedMessage(post.sender, message, address))
    }
}

/** Looks for invitations on the first of [relays], and for a session's messages wherever they are. */
class InMemoryTransport(private val self: ParticipantId, private vararg val relays: InMemoryRelay) : CollaborationTransport {
    override val connections = MutableStateFlow(emptyMap<String, TransportState>()).asStateFlow()

    var followed: Map<SessionId, Followed> = emptyMap()
        private set

    private fun relay(address: String?) = if (address == null) relays.first() else relays.first { it.address == address }

    override fun isRelay(relay: String) = relays.any { it.address == relay }

    override suspend fun send(recipient: ParticipantId, message: TransportMessage, relay: String?): TransportReceipt {
        relay(relay).post(InMemoryRelay.Post(self, recipient, message))
        return TransportReceipt(message.id, 0)
    }

    override suspend fun receive(handle: suspend (ReceivedMessage) -> Unit): Nothing = coroutineScope {
        for (relay in relays) launch {
            for (received in relay.inbox(self)) {
                val isExpected = if (received.message.isFirstContact) relay === relays.first()
                else followed[received.message.sessionId]?.let { relay(it.relay) === relay } != false
                if (isExpected) handle(received)
            }
        }
        awaitCancellation()
    }

    override fun follow(sessions: Map<SessionId, Followed>) {
        followed = sessions
    }
}

class InMemoryRepository(var saved: Snapshot = Snapshot()) : CollaborationRepository {
    var isFull = false

    override suspend fun load() = saved

    override suspend fun save(snapshot: Snapshot) {
        if (isFull) throw java.io.IOException("No space left")
        saved = snapshot
    }
}
