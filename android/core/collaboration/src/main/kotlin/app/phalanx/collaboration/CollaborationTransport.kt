package app.phalanx.collaboration

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import java.io.IOException
import java.security.SecureRandom

/** A person, by their payment code. */
@JvmInline
@Serializable
value class ParticipantId(val value: String)

@JvmInline
@Serializable
value class MessageId(val value: String) {
    companion object {
        fun random() = MessageId(randomHex(16))
    }
}

/** Only the people in a session know its ID, because it is sent encrypted. Transports may rely on that. */
@JvmInline
@Serializable
value class SessionId(val value: String) {
    companion object {
        val SHAPE = Regex("[0-9a-f]{64}")
        fun random() = SessionId(randomHex(32))
    }
}

class TransportMessage(
    val id: MessageId,
    val sessionId: SessionId,
    val payload: ByteArray,
    /** True for an invitation: the recipient doesn't know the session yet, so it has to go where they always look. */
    val isFirstContact: Boolean = false,
)

class ReceivedMessage(
    /** Proven by the transport, never just claimed by the message. */
    val authenticatedSender: ParticipantId,
    val message: TransportMessage,
    /** The relay it was left at. Null if the transport has only one. */
    val relay: String? = null,
)

/** The relay took the message. It says nothing about whether the recipient got it, let alone read it. */
class TransportReceipt(val messageId: MessageId, val acceptedAt: Long)

enum class TransportState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,

    /** It worked before, and the last attempt failed. */
    DEGRADED,

    /** Several attempts in a row failed. It keeps trying. */
    ERROR,
}

class TransportException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** The [people] in a session besides me, and the [relay] where they all leave its messages. Null means the transport's first one. */
data class Followed(val people: Set<ParticipantId>, val relay: String? = null)

/**
 * Carries encrypted messages between people, and knows nothing about what they mean. Messages can be lost, repeated,
 * late or out of order: [CollaborationManager] deals with that. What a transport has to guarantee is that nobody else
 * can read a message, and that [ReceivedMessage.authenticatedSender] really wrote it, for this recipient and session.
 */
interface CollaborationTransport {
    /** Of each relay in use, by its address. */
    val connections: StateFlow<Map<String, TransportState>>

    /** Whether [relay] could be the address of a relay. Others may send anything. */
    fun isRelay(relay: String): Boolean

    /**
     * Leaves [message] at [relay], or at the first one if that is null. Throws [TransportException] if the relay didn't take
     * it. Sending the same message again is harmless.
     */
    suspend fun send(recipient: ParticipantId, message: TransportMessage, relay: String? = null): TransportReceipt

    /**
     * Listens until it is cancelled or [handle] throws. A message counts as handled once [handle] returns, and may then be
     * deleted from the relay. Messages from different relays can come at the same time.
     */
    suspend fun receive(handle: suspend (ReceivedMessage) -> Unit): Nothing

    /** Which sessions to listen to. Invitations always arrive. */
    fun follow(sessions: Map<SessionId, Followed>)
}

private val random = SecureRandom()

private fun randomHex(bytes: Int) = ByteArray(bytes).also(random::nextBytes).toHex()

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
