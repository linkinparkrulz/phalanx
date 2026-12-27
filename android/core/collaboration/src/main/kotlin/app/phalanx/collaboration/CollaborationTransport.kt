package app.phalanx.collaboration

import kotlinx.coroutines.flow.Flow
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

/**
 * Carries encrypted messages between people, and knows nothing about what they mean. Messages can be lost, repeated,
 * late or out of order: [CollaborationManager] deals with that. What a transport has to guarantee is that nobody else
 * can read a message, and that [ReceivedMessage.authenticatedSender] really wrote it, for this recipient and session.
 */
interface CollaborationTransport {
    val connectionState: StateFlow<TransportState>

    suspend fun connect()

    suspend fun disconnect()

    /** Throws [TransportException] if the relay didn't take it. Sending the same message again is harmless. */
    suspend fun send(recipient: ParticipantId, message: TransportMessage): TransportReceipt

    /**
     * Listens for as long as it is collected. A message counts as handled once the collector returns, and may then be
     * deleted from the relay.
     */
    fun receive(): Flow<ReceivedMessage>

    /** Which sessions to listen to, with the other people in each. Invitations always arrive. */
    fun follow(sessions: Map<SessionId, Set<ParticipantId>>)
}

private val random = SecureRandom()

private fun randomHex(bytes: Int) = ByteArray(bytes).also(random::nextBytes).toHex()

internal fun ByteArray.toHex() = joinToString("") { "%02x".format(it) }
