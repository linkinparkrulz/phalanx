package app.phalanx.collaboration

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import java.util.concurrent.ConcurrentHashMap

/**
 * Carries messages inside one test, without encryption or any guarantee. [deliver] decides what arrives: the message,
 * several copies of it, something else, or nothing.
 */
class InMemoryRelay {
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
        inbox(post.recipient).trySend(ReceivedMessage(post.sender, message))
    }
}

class InMemoryTransport(private val self: ParticipantId, private val relay: InMemoryRelay) : CollaborationTransport {
    private val state = MutableStateFlow(TransportState.DISCONNECTED)
    override val connectionState = state.asStateFlow()

    var followed: Map<SessionId, Set<ParticipantId>> = emptyMap()
        private set

    override suspend fun connect() {
        state.value = TransportState.CONNECTED
    }

    override suspend fun disconnect() {
        state.value = TransportState.DISCONNECTED
    }

    override suspend fun send(recipient: ParticipantId, message: TransportMessage): TransportReceipt {
        relay.post(InMemoryRelay.Post(self, recipient, message))
        return TransportReceipt(message.id, 0)
    }

    override fun receive(): Flow<ReceivedMessage> = relay.inbox(self).receiveAsFlow()

    override fun follow(sessions: Map<SessionId, Set<ParticipantId>>) {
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
