package app.phalanx.soroban

import app.phalanx.collaboration.CollaborationTransport
import app.phalanx.collaboration.Followed
import app.phalanx.collaboration.MessageId
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.ReceivedMessage
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportException
import app.phalanx.collaboration.TransportMessage
import app.phalanx.collaboration.TransportReceipt
import app.phalanx.collaboration.TransportState
import com.samourai.soroban.client.endpoint.SorobanEncrypter
import com.samourai.soroban.client.meeting.SorobanMessageWithSender
import com.samourai.soroban.client.rpc.RpcMode
import com.samourai.wallet.bip47.rpc.PaymentCode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest
import java.util.Base64
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap

/**
 * Real messages between payment codes over Soroban, with Ashigaru's own client: its encryption, its "message with
 * sender" format and its server calls. What it doesn't take over is everything above that, which is about Cahoots.
 *
 * A Soroban keeps notes on boards. Two kinds are used here:
 * - Everyone's inbox, for invitations. As in Ashigaru, its name follows from the payment code, and the sender's payment
 *   code is readable on it.
 * - One board for each person in a session. Its name follows from the session's secret ID, and nothing on it says who
 *   wrote it.
 *
 * Sorobans don't reliably pass notes on to each other, so each session has its own relay, and each person has theirs for
 * invitations. This listens at all of them at once, so a relay that is down doesn't hold up the others.
 */
class AshigaruSorobanTransport(
    private val identity: PayNymIdentity,
    private val relays: SorobanRelays,
    private val configuration: SorobanConfiguration,
) : CollaborationTransport {
    private val states = MutableStateFlow<Map<String, TransportState>>(emptyMap())
    override val connections = states.asStateFlow()

    /** Where I look for invitations. The first is the one on my card, and the rest are from before. */
    private val inboxes = MutableStateFlow<List<String>>(emptyList())
    private val followed = MutableStateFlow<Map<SessionId, Followed>>(emptyMap())
    private val known = ConcurrentHashMap<String, Relay>()

    private class Relay(val address: String, val client: SorobanClient) {
        @Volatile var failures = 0
    }

    /** Notes that turned out to be useless, so that each is only looked at once. */
    private val useless = Collections.synchronizedSet(object : LinkedHashSet<String>() {
        override fun add(element: String) = super.add(element).also { if (size > MAX_USELESS) remove(first()) }
    })

    /** Looks for invitations at [relays] from now on. New ones are expected at the first. */
    fun lookAt(relays: List<String>) {
        inboxes.value = relays
    }

    override fun isRelay(relay: String) = relay.length <= MAX_ADDRESS_CHARS && relays.at(relay) != null

    private fun relay(address: String?): Relay {
        val name = address ?: inboxes.value.firstOrNull() ?: throw TransportException("No relay is chosen")
        return known.getOrPut(name) { Relay(name, SorobanClient(relays.at(name) ?: throw TransportException("Not a relay's address"))) }
    }

    override suspend fun send(recipient: ParticipantId, message: TransportMessage, relay: String?): TransportReceipt {
        val at = relay(relay)
        val note = withContext(Dispatchers.Default) { encrypt(recipient, message) }
        val board = if (message.isFirstContact) inbox(recipient) else board(message.sessionId, recipient)
        tracked(at) { at.client.add(board, note, RpcMode.NORMAL) }
        return TransportReceipt(message.id, System.currentTimeMillis())
    }

    override fun follow(sessions: Map<SessionId, Followed>) {
        followed.value = sessions
    }

    override suspend fun receive(handle: suspend (ReceivedMessage) -> Unit): Nothing = coroutineScope {
        val listening = mutableMapOf<String, Job>()
        combine(inboxes, followed) { inboxes, sessions -> (inboxes + sessions.values.mapNotNull { it.relay }).toSet() }.collect { wanted ->
            for (address in listening.keys - wanted) {
                listening.remove(address)?.cancel()
                states.update { it - address }
            }
            for (address in wanted - listening.keys) listening[address] = launch { listen(relay(address), handle) }
        }
        awaitCancellation()
    }

    private suspend fun listen(relay: Relay, handle: suspend (ReceivedMessage) -> Unit) {
        relay.failures = 0
        states.update { it + (relay.address to TransportState.CONNECTING) }
        while (true) {
            if (relay.address in inboxes.value) read(relay, inbox(identity.id), handle) { openFirstContact(it) }
            for ((session, others) in followed.value) {
                if ((others.relay ?: inboxes.value.firstOrNull()) != relay.address) continue
                read(relay, board(session, identity.id), handle) { open(it, session, others.people) }
            }
            delay(configuration.pollEvery * (1 + minOf(relay.failures, 5)))
        }
    }

    private suspend fun read(relay: Relay, board: String, handle: suspend (ReceivedMessage) -> Unit, open: (String) -> ReceivedMessage?) {
        val notes = try {
            tracked(relay) { relay.client.list(board) }
        } catch (_: TransportException) {
            return
        }
        for (note in notes) {
            if (note in useless) continue
            val message = if (note.length > MAX_NOTE_CHARS) null else withContext(Dispatchers.Default) { open(note) }
            if (message == null) {
                useless += note
                continue
            }
            handle(ReceivedMessage(message.authenticatedSender, message.message, relay.address))
            // As Ashigaru does. If this fails, the note comes again and is recognised by its message ID.
            try {
                relay.client.remove(board, note)
            } catch (_: TransportException) {
            }
        }
    }

    private suspend fun <T> tracked(relay: Relay, action: suspend () -> T): T = try {
        action().also {
            relay.failures = 0
            states.update { it + (relay.address to TransportState.CONNECTED) }
        }
    } catch (e: TransportException) {
        relay.failures++
        states.update {
            val old = it[relay.address] ?: TransportState.CONNECTING
            val new = if (relay.failures >= 3) TransportState.ERROR else if (old == TransportState.CONNECTED) TransportState.DEGRADED else old
            it + (relay.address to new)
        }
        throw e
    }

    private fun encrypt(recipient: ParticipantId, message: TransportMessage): String {
        if (!PayNymIdentity.isPaymentCode(recipient.value)) throw TransportException("Not a payment code")
        val letter = Letter(
            identity.id, recipient, message.sessionId, message.id, message.isFirstContact, Base64.getEncoder().encodeToString(message.payload),
        )
        val text = SorobanEncrypter(PaymentCode(recipient.value)).encrypt(identity.encrypter, json.encodeToString(Letter.serializer(), letter))
        return if (message.isFirstContact) SorobanMessageWithSender.toPayload(PaymentCode(identity.id.value), text) else text
    }

    private fun openFirstContact(note: String): ReceivedMessage? {
        val signed = try {
            SorobanMessageWithSender.parse(note)
        } catch (_: Exception) {
            return null
        }
        val sender = ParticipantId(signed.sender.toString())
        val letter = decrypt(signed.payload, sender)?.takeIf { it.isFirstContact } ?: return null
        return letter.received()
    }

    /** Nothing on the note says who wrote it, so it tries everyone's key. */
    private fun open(note: String, session: SessionId, people: Set<ParticipantId>): ReceivedMessage? {
        val letter = people.firstNotNullOfOrNull { decrypt(note, it) } ?: return null
        return letter.takeIf { it.session == session && !it.isFirstContact }?.received()
    }

    /**
     * The key is the same in both directions, so the relay could return my own message to me as if the other person had
     * written it. That is why the names inside have to match too.
     */
    private fun decrypt(text: String, sender: ParticipantId): Letter? = try {
        if (!PayNymIdentity.isPaymentCode(sender.value)) null
        else json.decodeFromString(Letter.serializer(), SorobanEncrypter(PaymentCode(sender.value)).decrypt(identity.encrypter, text))
            .takeIf { it.from == sender && it.to == identity.id && it.from != it.to }
    } catch (_: Exception) {
        // Ashigaru's code throws many kinds. All of them mean that this isn't a message from [sender].
        null
    }

    private fun Letter.received(): ReceivedMessage? = try {
        ReceivedMessage(from, TransportMessage(id, session, Base64.getDecoder().decode(payload), isFirstContact))
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun inbox(person: ParticipantId) = name("inbox", person.value)

    private fun board(session: SessionId, recipient: ParticipantId) = name("session", session.value, recipient.value)

    /** Hashed, as in Ashigaru, and with Phalanx's name in it so that it never meets Ashigaru's own boards. */
    private fun name(vararg parts: String): String {
        val text = (listOf("phalanx", "1", configuration.network) + parts).joinToString("/")
        return MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** What is encrypted. */
    @Serializable
    private class Letter(
        val from: ParticipantId,
        val to: ParticipantId,
        val session: SessionId,
        val id: MessageId,
        val isFirstContact: Boolean,
        val payload: String,
    )

    private companion object {
        val json = Json { ignoreUnknownKeys = true }
        const val MAX_NOTE_CHARS = 256 * 1024
        const val MAX_USELESS = 1000
        const val MAX_ADDRESS_CHARS = 200
    }
}
