package app.phalanx.collaboration

import app.phalanx.collaboration.CollaborationMessageType.ACKNOWLEDGEMENT
import app.phalanx.collaboration.CollaborationMessageType.ERROR
import app.phalanx.collaboration.CollaborationMessageType.INVITATION
import app.phalanx.collaboration.CollaborationMessageType.INVITATION_ACCEPTED
import app.phalanx.collaboration.CollaborationMessageType.INVITATION_DECLINED
import app.phalanx.collaboration.CollaborationMessageType.SESSION_CANCELLED
import app.phalanx.collaboration.CollaborationMessageType.WALLET_READY
import app.phalanx.collaboration.CollaborationState.AWAITING_PARTICIPANTS
import app.phalanx.collaboration.CollaborationState.AWAITING_REVIEW
import app.phalanx.collaboration.CollaborationState.CANCELLED
import app.phalanx.collaboration.CollaborationState.COMPLETED
import app.phalanx.collaboration.CollaborationState.DECLINED
import app.phalanx.collaboration.CollaborationState.EXPIRED
import app.phalanx.collaboration.CollaborationState.FAILED
import app.phalanx.collaboration.CollaborationState.INVITING
import app.phalanx.collaboration.CollaborationState.IN_PROGRESS
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Runs one person's sessions. Everyone talks to everyone directly, and nobody's word is taken for what somebody else
 * agreed to.
 *
 * The transport may lose, repeat or reorder messages. So each message is saved before it is sent, sent again until its
 * recipient confirms it, and acted on once. What people said is kept as a set of facts, so the order doesn't matter.
 */
class CollaborationManager(
    private val self: ParticipantId,
    private val network: String,
    private val transport: CollaborationTransport,
    private val repository: CollaborationRepository,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var book: Snapshot? = null
    private var followed: Map<SessionId, Set<ParticipantId>>? = null
    private val current = MutableStateFlow<List<CollaborationSession>>(emptyList())

    /** Newest first. */
    val sessions = current.asStateFlow()

    /** Reads what was saved. Everything else does this first too. */
    suspend fun open() = change { it }

    /** Sends and receives until it is cancelled. Nothing moves without it. */
    suspend fun run(): Unit = coroutineScope {
        open()
        launch {
            while (true) {
                try {
                    transport.receive().collect { handle(it) }
                } catch (_: IOException) {
                    // The message is still on the relay, or will be sent again.
                }
                delay(RETRY_AFTER)
            }
        }
        while (true) {
            val pause = try {
                sendWhatIsDue()
            } catch (_: IOException) {
                RETRY_AFTER
            }
            withTimeoutOrNull(pause) { wake.receive() }
        }
    }

    /** Invites [people] to a wallet that needs [threshold] of everyone, me included. */
    suspend fun invite(walletName: String, threshold: Int, people: List<ParticipantId>, lifetime: Duration = 30.minutes): SessionId {
        val now = clock()
        val terms = WalletTerms(walletName, threshold, listOf(self) + people, network, now, now + lifetime.inWholeMilliseconds)
        terms.problem()?.let { throw IllegalArgumentException("$it") }
        require(lifetime.isPositive() && lifetime <= MAX_LIFETIME)
        val session = CollaborationSession(SessionId.random(), CollaborationSessionType.WALLET_CREATION, INVITING, self, terms, setOf(self))
        change { it.with(session).tellOthers(session, INVITATION, terms) }
        return session.id
    }

    suspend fun accept(id: SessionId) = changeSession(id) { session ->
        if (session.state != AWAITING_REVIEW) return@changeSession this
        val mine = session.copy(state = AWAITING_PARTICIPANTS, accepted = session.accepted + self)
        with(mine).tellOthers(mine, INVITATION_ACCEPTED, Agreement(mine.fingerprint)).advance(id)
    }

    suspend fun decline(id: SessionId) = changeSession(id) { session ->
        if (session.state != AWAITING_REVIEW) this else end(session, DECLINED, self).tellOthers(session, INVITATION_DECLINED, NOTHING)
    }

    suspend fun cancel(id: SessionId) = changeSession(id) { session ->
        if (!session.canCancel) this else end(session, CANCELLED, self).tellOthers(session, SESSION_CANCELLED, NOTHING)
    }

    /** Hides a session that is over. */
    suspend fun dismiss(id: SessionId) = changeSession(id) { session ->
        if (session.state.isOver) with(session.copy(isDismissed = true)) else this
    }

    private suspend fun changeSession(id: SessionId, action: Snapshot.(CollaborationSession) -> Snapshot) = change { book ->
        book.session(id)?.let { book.action(it) } ?: book
    }

    /** Saves before anything is shown or sent. If saving fails, nothing has changed. */
    private suspend fun change(action: (Snapshot) -> Snapshot) = lock.withLock {
        val old = book ?: repository.load()
        val new = action(old.withoutExpired())
        if (new != old) repository.save(new)
        // Those that are over too: someone may still be waiting for a confirmation.
        val live = new.sessions.filter { clock() < it.terms.expiresAt }.associate { it.id to it.others.toSet() }
        if (live != followed) transport.follow(live)
        followed = live
        if (new == book) return@withLock
        book = new
        current.value = new.sessions.filter { !it.isDismissed }.sortedByDescending { it.terms.createdAt }
        wake.trySend(Unit)
    }

    private fun Snapshot.withoutExpired(): Snapshot {
        val now = clock()
        val (live, late) = sessions.partition { now < it.terms.expiresAt }
        if (late.isEmpty()) return this
        val ids = live.map { it.id }.toSet()
        return Snapshot(
            sessions.filter { it.id in ids || !it.isDismissed }.map { if (it.id in ids || it.state.isOver) it else it.copy(state = EXPIRED) },
            outbox.filter { it.session in ids },
            seen.filterKeys { it in ids },
        )
    }

    private suspend fun sendWhatIsDue(): Duration {
        change { it }
        val due = lock.withLock { book!!.outbox.filter { it.dueAt <= clock() } }
        coroutineScope { for (message in due) launch { send(message) } }
        val next = lock.withLock {
            book!!.outbox.map { it.dueAt } + book!!.sessions.map { it.terms.expiresAt }.filter { it > clock() }
        }.minOrNull() ?: return MAX_PAUSE
        return (next - clock()).milliseconds.coerceIn(1.milliseconds, MAX_PAUSE)
    }

    private suspend fun send(message: Outgoing) {
        val isSent = try {
            val payload = message.payload.encodeToByteArray()
            transport.send(message.recipient, TransportMessage(message.id, message.session, payload, message.type == INVITATION))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        change { book ->
            when {
                // Whoever needs it again sends their message again.
                message.type == ACKNOWLEDGEMENT && isSent -> book.copy(outbox = book.outbox.filter { it.id != message.id })
                !isSent -> book.copy(outbox = book.outbox.map { if (it.id == message.id) it.copy(dueAt = clock().after(RETRY_AFTER)) else it })
                else -> book.copy(
                    outbox = book.outbox.map {
                        if (it.id != message.id) it else it.copy(timesSent = it.timesSent + 1, dueAt = clock().after(RESEND_AFTER * minOf(it.timesSent + 1, 3)))
                    },
                ).invited(message.session)
            }
        }
    }

    /** The invitations are out once the relay has taken each of them, or its recipient has confirmed it. */
    private fun Snapshot.invited(id: SessionId): Snapshot {
        val session = session(id)?.takeIf { it.state == INVITING } ?: return this
        val isWaiting = outbox.any { it.session == id && it.type == INVITATION && it.timesSent == 0 }
        return if (isWaiting) this else with(session.copy(state = AWAITING_PARTICIPANTS))
    }

    private suspend fun handle(received: ReceivedMessage) {
        val message = received.message
        val envelope = Envelope.decode(message.payload)?.takeIf { it.network == network } ?: return
        change { it.apply(received.authenticatedSender, message, envelope) }
    }

    private fun Snapshot.apply(sender: ParticipantId, message: TransportMessage, envelope: Envelope): Snapshot {
        val session = session(message.sessionId)
        if (session == null) {
            // Anything but an invitation has to wait until the invitation has arrived. Without a confirmation, it is sent again.
            val new = envelope.takeIf { it.type == INVITATION }?.let { invitation(sender, message.sessionId, it) } ?: return this
            return with(new).confirm(sender, message)
        }
        if (sender !in session.others || clock() >= session.terms.expiresAt) return this
        if (envelope.type == ACKNOWLEDGEMENT) {
            val id = envelope.read<Acknowledgement>()?.messageId
            return copy(outbox = outbox.filter { it.id != id || it.recipient != sender || it.session != session.id }).invited(session.id)
        }
        if (message.id in seen[session.id].orEmpty()) return confirm(sender, message)
        return when (envelope.type) {
            INVITATION -> agreement(session, sender, envelope.read<WalletTerms>()?.fingerprint(session.id)) { this }
            INVITATION_ACCEPTED -> agreement(session, sender, envelope.read<Agreement>()?.fingerprint) {
                with(session.copy(accepted = session.accepted + sender)).advance(session.id)
            }
            WALLET_READY -> agreement(session, sender, envelope.read<Agreement>()?.fingerprint) {
                // Being ready includes having agreed, and that message may still be on its way.
                with(session.copy(accepted = session.accepted + sender, ready = session.ready + sender)).advance(session.id)
            }
            INVITATION_DECLINED -> if (session.state.isOver) this else end(session, DECLINED, sender)
            SESSION_CANCELLED -> if (session.state.isOver) this else end(session, CANCELLED, sender)
            ERROR -> if (session.state.isOver) this else end(session, FAILED, sender, envelope.read<Fault>()?.code)
            ACKNOWLEDGEMENT -> this
        }.confirm(sender, message)
    }

    /** Null unless it is a sound invitation from the person who sent it, to me, for this network. */
    private fun Snapshot.invitation(sender: ParticipantId, id: SessionId, envelope: Envelope): CollaborationSession? {
        val terms = envelope.read<WalletTerms>() ?: return null
        val now = clock()
        val isMine = terms.participants.firstOrNull() == sender && self in terms.participants && sender != self
        val isTimely = terms.expiresAt > now && terms.expiresAt <= now.after(MAX_LIFETIME + CLOCK_DIFFERENCE)
        if (!SessionId.SHAPE.matches(id.value) || terms.network != network || terms.problem() != null || !isMine || !isTimely) return null
        // Anyone who knows my payment code can invite me.
        if (sessions.count { it.state == AWAITING_REVIEW } >= MAX_UNANSWERED) return null
        return CollaborationSession(id, CollaborationSessionType.WALLET_CREATION, AWAITING_REVIEW, self, terms, setOf(sender))
    }

    private inline fun Snapshot.agreement(session: CollaborationSession, sender: ParticipantId, fingerprint: String?, action: Snapshot.() -> Snapshot) = when {
        session.state.isOver -> this
        fingerprint == session.fingerprint -> action()
        else -> end(session, FAILED, sender, CollaborationError.INCONSISTENT_TERMS)
            .tellOthers(session, ERROR, Fault(CollaborationError.INCONSISTENT_TERMS))
    }

    private fun Snapshot.advance(id: SessionId): Snapshot {
        var session = session(id) ?: return this
        var book = this
        val everyone = session.terms.participants.toSet()
        if (session.canCancel && session.accepted == everyone) {
            session = session.copy(state = IN_PROGRESS, ready = session.ready + self)
            book = book.with(session).tellOthers(session, WALLET_READY, Agreement(session.fingerprint))
        }
        if (session.state == IN_PROGRESS && session.ready == everyone) book = book.with(session.copy(state = COMPLETED))
        return book
    }

    /** What was still going to be sent about the session no longer matters, except confirmations. */
    private fun Snapshot.end(session: CollaborationSession, state: CollaborationState, by: ParticipantId, error: CollaborationError? = null) =
        copy(outbox = outbox.filter { it.session != session.id || it.type == ACKNOWLEDGEMENT })
            .with(session.copy(state = state, endedBy = by, error = error))

    private fun Snapshot.session(id: SessionId) = sessions.find { it.id == id }

    private fun Snapshot.with(session: CollaborationSession) = copy(sessions = sessions.filter { it.id != session.id } + session)

    private inline fun <reified T> Snapshot.tellOthers(session: CollaborationSession, type: CollaborationMessageType, body: T): Snapshot {
        val payload = Envelope.of(type, network, body).encode().decodeToString()
        return copy(outbox = outbox + session.others.map { Outgoing(MessageId.random(), session.id, it, type, payload) })
    }

    private fun Snapshot.confirm(sender: ParticipantId, message: TransportMessage): Snapshot {
        val payload = Envelope.of(ACKNOWLEDGEMENT, network, Acknowledgement(message.id)).encode().decodeToString()
        val isWaiting = outbox.any { it.type == ACKNOWLEDGEMENT && it.recipient == sender && it.payload == payload }
        return copy(
            outbox = if (isWaiting) outbox else outbox + Outgoing(MessageId.random(), message.sessionId, sender, ACKNOWLEDGEMENT, payload),
            seen = seen + (message.sessionId to seen[message.sessionId].orEmpty() + message.id),
        )
    }

    private fun Long.after(duration: Duration) = this + duration.inWholeMilliseconds

    companion object {
        /** Longer than anyone waits with the app open. */
        val MAX_LIFETIME = 24.hours

        /** How far apart two phones' clocks may be. */
        private val CLOCK_DIFFERENCE = 10.minutes
        private const val MAX_UNANSWERED = 20

        /** After 30, 60, and then every 90 seconds. Soroban keeps a message for 3 minutes. */
        private val RESEND_AFTER = 30.seconds
        private val RETRY_AFTER = 10.seconds
        private val MAX_PAUSE = 30.seconds
        private val NOTHING = emptyMap<String, String>()
    }
}
