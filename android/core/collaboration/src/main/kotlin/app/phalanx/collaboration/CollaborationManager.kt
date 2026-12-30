package app.phalanx.collaboration

import app.phalanx.collaboration.CollaborationMessageType.ACKNOWLEDGEMENT
import app.phalanx.collaboration.CollaborationMessageType.ERROR
import app.phalanx.collaboration.CollaborationMessageType.INVITATION
import app.phalanx.collaboration.CollaborationMessageType.INVITATION_ACCEPTED
import app.phalanx.collaboration.CollaborationMessageType.INVITATION_DECLINED
import app.phalanx.collaboration.CollaborationMessageType.PHONE
import app.phalanx.collaboration.CollaborationMessageType.SESSION_CANCELLED
import app.phalanx.collaboration.CollaborationMessageType.SIGNING
import app.phalanx.collaboration.CollaborationMessageType.TRANSACTION_BROADCAST
import app.phalanx.collaboration.CollaborationMessageType.WALLET_READY
import app.phalanx.collaboration.CollaborationMessageType.WALLET_SETUP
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
import java.util.Base64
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
 *
 * It doesn't make the wallet or sign with it. Whoever does follows [sessions], and uses [offerDevice], [exchange],
 * [confirmCode], [walletReady], [announce], [acceptPhone] and [fail].
 *
 * A finished wallet's session stays open until its owner deletes the wallet, because its payments go through it.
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
    private var followed: Map<SessionId, Followed>? = null
    private val current = MutableStateFlow<List<CollaborationSession>>(emptyList())

    /** Newest first. */
    val sessions = current.asStateFlow()

    /**
     * Reads what was saved. Everything else does this first too. Sessions from before they named their relay stay at
     * [relay], the only one that everyone in them used.
     */
    suspend fun open(relay: String? = null) = change { book ->
        if (relay == null || book.sessions.all { it.terms.relay != null }) book
        else book.copy(sessions = book.sessions.map { if (it.terms.relay != null) it else it.copy(terms = it.terms.copy(relay = relay)) })
    }

    /** Sends and receives until it is cancelled. Nothing moves without it. */
    suspend fun run(): Unit = coroutineScope {
        open()
        launch {
            while (true) {
                try {
                    transport.receive(::handle)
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

    /**
     * Invites [people] to a wallet that needs [threshold] of everyone, me included. Its messages all go through [relay].
     * Each invitation is left where that person looks for them, if [inboxes] says so, and otherwise at [relay] too.
     */
    suspend fun invite(
        walletName: String, threshold: Int, people: List<ParticipantId>, lifetime: Duration = 30.minutes,
        relay: String? = null, inboxes: Map<ParticipantId, String> = emptyMap(),
    ): SessionId {
        val now = clock()
        val terms = WalletTerms(walletName, threshold, listOf(self) + people, network, now, now + lifetime.inWholeMilliseconds, relay)
        terms.problem()?.let { throw IllegalArgumentException("$it") }
        require(lifetime.isPositive() && lifetime <= MAX_LIFETIME)
        val session = CollaborationSession(SessionId.random(), CollaborationSessionType.WALLET_CREATION, INVITING, self, terms, setOf(self))
        val invitations = session.others.map { outgoing(session.id, it, INVITATION, terms).copy(relay = inboxes[it] ?: relay) }
        change { it.with(session).copy(outbox = it.outbox + invitations) }
        return session.id
    }

    /**
     * Leaves the invitation for [person] at [relays] too, because nobody knows where they look. It is the same message
     * everywhere, so they see it once, and it is no longer sent anywhere once they have confirmed it.
     */
    suspend fun leaveAt(id: SessionId, person: ParticipantId, relays: Collection<String>) = changeSession(id) { session ->
        val copies = outbox.filter { it.session == id && it.recipient == person && it.type == INVITATION }
        val first = copies.firstOrNull() ?: return@changeSession this
        val new = relays.toSet().filter(transport::isRelay) - copies.mapNotNull { it.relay ?: session.terms.relay }.toSet()
        copy(outbox = outbox + new.map { first.copy(relay = it, timesSent = 0, dueAt = 0) })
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

    /** Everybody accepted, and this phone has made its key for the wallet. */
    suspend fun offerDevice(id: SessionId, device: String) = changeSession(id) { session ->
        if (session.state != IN_PROGRESS || self in session.devices) return@changeSession this
        val mine = session.copy(devices = session.devices + (self to device))
        with(mine).tellOthers(mine, WALLET_SETUP, Setup(mine.fingerprint, device))
    }

    /**
     * Forgets the letters in [taken], and sends [letters]. A new letter contains everything that its recipient hasn't
     * answered yet, so it takes the place of one that they haven't confirmed.
     */
    suspend fun exchange(id: SessionId, taken: Set<MessageId>, letters: Map<ParticipantId, ByteArray>) = changeSession(id) { session ->
        val device = session.devices[self]
        if (session.state != IN_PROGRESS && !session.canPay || device == null) return@changeSession this
        val old = outbox.filter { it.session == id && it.recipient in letters && it.isLetter }.toSet()
        val new = letters.map { (person, bytes) ->
            val text = Base64.getEncoder().encodeToString(bytes)
            val message = if (session.canPay) outgoing(session.id, person, SIGNING, Signing(session.fingerprint, text))
            else outgoing(session.id, person, WALLET_SETUP, Setup(session.fingerprint, device, text))
            message.copy(isLetter = true)
        }
        with(session.copy(letters = session.letters.filter { it.id !in taken })).copy(outbox = outbox - old + new)
    }

    /** I compared the code with everybody. It gives the phones more time to finish. */
    suspend fun confirmCode(id: SessionId) = changeSession(id) { session ->
        if (session.state != IN_PROGRESS) this else with(session.copy(isCodeConfirmed = true))
    }

    /** This phone's share is saved, and [wallet] is the hash of the wallet's public descriptors. */
    suspend fun walletReady(id: SessionId, wallet: String) = changeSession(id) { session ->
        if (session.state != IN_PROGRESS || session.isReady) return@changeSession this
        if (session.wallets.values.any { it != wallet }) return@changeSession fail(session, CollaborationError.DIFFERENT_WALLET)
        val mine = session.copy(wallets = session.wallets + (self to wallet))
        with(mine).tellOthers(mine, WALLET_READY, Ready(mine.fingerprint, wallet)).advance(id)
    }

    /** This phone's Dojo has taken the payment with this transaction ID. */
    suspend fun announce(id: SessionId, txid: String) = changeSession(id) { session ->
        if (!session.canPay || session.broadcasts[txid] == self) return@changeSession this
        with(session.withBroadcast(txid, self)).tellOthers(session, TRANSACTION_BROADCAST, Broadcast(session.fingerprint, txid))
    }

    /** This phone's wallet library now uses [device] for [person], who came back on a new phone. */
    suspend fun acceptPhone(id: SessionId, person: ParticipantId, device: String) = changeSession(id) { session ->
        val mine = session.devices[self]
        if (!session.canPay || session.newPhones[person] != device || mine == null) return@changeSession this
        with(session.copy(devices = session.devices + (person to device), newPhones = session.newPhones - person))
            .copy(outbox = outbox + outgoing(id, person, PHONE, PhoneKey(session.fingerprint, mine, accepts = device)))
    }

    /** This phone can't or won't go on. Too late once it has said that its wallet is ready. */
    suspend fun fail(id: SessionId, error: CollaborationError, reason: String? = null) = changeSession(id) { session ->
        if (session.state != IN_PROGRESS || session.isReady) this else fail(session, error, by = self, reason = reason)
    }

    /** Leaves a finished wallet's messages at another relay from now on. They only arrive once everyone in it has done the same. */
    suspend fun move(id: SessionId, relay: String) = changeSession(id) { session ->
        if (session.canPay && transport.isRelay(relay)) with(session.copy(terms = session.terms.copy(relay = relay))) else this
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
        val live = new.sessions.filter { new.isOpen(it) }.associate { it.id to Followed(it.others.toSet(), it.terms.relay) }
        if (live != followed) transport.follow(live)
        followed = live
        if (new == book) return@withLock
        book = new
        current.value = new.sessions.filter { !it.isDismissed }.sortedByDescending { it.terms.createdAt }
        wake.trySend(Unit)
    }

    /** Whether this phone still listens for a session, and sends what is left. */
    private fun Snapshot.isOpen(session: CollaborationSession) = session.canPay || clock() < session.closesAt ||
        session.state == COMPLETED && !session.isDismissed && outbox.any { it.session == session.id && it.type == WALLET_READY }

    /**
     * Nobody can see their wallet as finished before I say that mine is ready. So until then, I can stop. After that,
     * someone may be missing only a last message, and I go on until everybody is done.
     */
    private val CollaborationSession.closesAt get() = when {
        state == IN_PROGRESS && isReady -> Long.MAX_VALUE
        completedAt != null -> maxOf(terms.expiresAt, completedAt.after(TIME_TO_FINISH))
        isCodeConfirmed -> terms.expiresAt.after(TIME_TO_FINISH)
        else -> terms.expiresAt
    }

    private fun Snapshot.withoutExpired(): Snapshot {
        val (live, late) = sessions.partition { isOpen(it) }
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
        val due = lock.withLock {
            val relays = book!!.sessions.associate { it.id to it.terms.relay }
            book!!.outbox.filter { it.dueAt <= clock() }.map { it to if (it.type == INVITATION && it.relay != null) it.relay else relays[it.session] }
        }
        coroutineScope { for ((message, relay) in due) launch { send(message, relay) } }
        val next = lock.withLock {
            book!!.outbox.map { it.dueAt } + book!!.sessions.map { it.closesAt }.filter { it > clock() }
        }.minOrNull() ?: return MAX_PAUSE
        return (next - clock()).milliseconds.coerceIn(1.milliseconds, MAX_PAUSE)
    }

    private suspend fun send(message: Outgoing, relay: String?) {
        val isSent = try {
            val payload = message.payload.encodeToByteArray()
            transport.send(message.recipient, TransportMessage(message.id, message.session, payload, message.type == INVITATION), relay)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        // An invitation can have copies for other relays, with the same ID.
        fun Outgoing.isThis() = id == message.id && this.relay == message.relay
        change { book ->
            when {
                // Whoever needs it again sends their message again.
                message.type == ACKNOWLEDGEMENT && isSent -> book.copy(outbox = book.outbox.filter { it.id != message.id })
                !isSent -> book.copy(outbox = book.outbox.map { if (it.isThis()) it.copy(dueAt = clock().after(RETRY_AFTER)) else it })
                else -> book.copy(
                    outbox = book.outbox.map {
                        if (!it.isThis()) it else it.copy(timesSent = it.timesSent + 1, dueAt = clock().after(RESEND_AFTER * minOf(it.timesSent + 1, 3)))
                    },
                ).invited(message.session)
            }
        }
    }

    /** The invitations are out once a relay has taken one for each person, or they have confirmed it. */
    private fun Snapshot.invited(id: SessionId): Snapshot {
        val session = session(id)?.takeIf { it.state == INVITING } ?: return this
        val isWaiting = outbox.filter { it.session == id && it.type == INVITATION }.groupBy { it.recipient }.values.any { copies -> copies.all { it.timesSent == 0 } }
        return if (isWaiting) this else with(session.copy(state = AWAITING_PARTICIPANTS))
    }

    private suspend fun handle(received: ReceivedMessage) {
        val message = received.message
        val envelope = Envelope.decode(message.payload)?.takeIf { it.network == network } ?: return
        change { it.apply(received.authenticatedSender, message, envelope, received.relay) }
    }

    private fun Snapshot.apply(sender: ParticipantId, message: TransportMessage, envelope: Envelope, relay: String?): Snapshot {
        val session = session(message.sessionId)
        if (session == null) {
            // Anything but an invitation has to wait until the invitation has arrived. Without a confirmation, it is sent again.
            val new = envelope.takeIf { it.type == INVITATION }?.let { invitation(sender, message.sessionId, it, relay) } ?: return this
            return with(new).confirm(sender, message)
        }
        if (sender !in session.others || !isOpen(session)) return this
        if (envelope.type == ACKNOWLEDGEMENT) {
            val id = envelope.read<Acknowledgement>()?.messageId
            val (confirmed, left) = outbox.partition { it.id == id && it.recipient == sender && it.session == session.id }
            val new = if (confirmed.any { it.type == INVITATION }) with(session.copy(reached = session.reached + sender)) else this
            return new.copy(outbox = left).invited(session.id)
        }
        if (message.id in seen[session.id].orEmpty()) return confirm(sender, message)
        // Without a confirmation it comes again later. Only a changed app sends so many at once.
        if (envelope.type in setOf(WALLET_SETUP, SIGNING) && session.letters.count { it.from == sender } >= MAX_WAITING_LETTERS) return this
        // Nor does a phone confirm these before its wallet is finished, or once it is deleted.
        if (envelope.type in setOf(SIGNING, TRANSACTION_BROADCAST, PHONE) && !session.canPay) return this
        return when (envelope.type) {
            INVITATION -> agreement(session, sender, envelope.read<WalletTerms>()?.fingerprint(session.id)) { this }
            INVITATION_ACCEPTED -> agreement(session, sender, envelope.read<Agreement>()?.fingerprint) {
                with(session.copy(accepted = session.accepted + sender)).advance(session.id)
            }
            WALLET_SETUP -> {
                val body = envelope.read<Setup>()
                agreement(session, sender, body?.fingerprint) { setup(session, sender, message.id, body!!) }
            }
            WALLET_READY -> {
                val body = envelope.read<Ready>()
                agreement(session, sender, body?.fingerprint) {
                    if (session.wallets.values.any { it != body!!.wallet }) fail(session, CollaborationError.DIFFERENT_WALLET, by = sender)
                    else with(session.copy(wallets = session.wallets + (sender to body!!.wallet))).advance(session.id)
                }
            }
            SIGNING -> {
                val body = envelope.read<Signing>()?.takeIf { it.fingerprint == session.fingerprint }
                if (body == null) this else with(session.copy(letters = session.letters + SetupLetter(message.id, sender, body.letter)))
            }
            TRANSACTION_BROADCAST -> {
                val body = envelope.read<Broadcast>()?.takeIf { it.fingerprint == session.fingerprint && TXID.matches(it.txid) }
                if (body == null || body.txid in session.broadcasts) this else with(session.withBroadcast(body.txid, sender))
            }
            PHONE -> {
                val body = envelope.read<PhoneKey>()?.takeIf { it.fingerprint == session.fingerprint }
                if (body == null) this else with(session.withPhone(sender, body))
            }
            INVITATION_DECLINED -> if (session.state.isOver) this else end(session, DECLINED, sender)
            SESSION_CANCELLED -> if (session.state.isOver) this else end(session, CANCELLED, sender)
            ERROR -> if (session.state.isOver) this else end(session, FAILED, sender, envelope.read<Fault>()?.code)
            ACKNOWLEDGEMENT -> this
        }.confirm(sender, message)
    }

    /**
     * Null unless it is a sound invitation from the person who sent it, to me, for this network. One that names no relay
     * comes from an older app, which only knows the one where it left the invitation.
     */
    private fun Snapshot.invitation(sender: ParticipantId, id: SessionId, envelope: Envelope, relay: String?): CollaborationSession? {
        val terms = envelope.read<WalletTerms>()?.let { it.copy(relay = it.relay ?: relay) } ?: return null
        if (terms.relay?.let(transport::isRelay) == false) return null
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
        else -> fail(session, CollaborationError.INCONSISTENT_TERMS, by = sender)
    }

    private fun Snapshot.setup(session: CollaborationSession, sender: ParticipantId, id: MessageId, body: Setup): Snapshot {
        if (session.devices[sender].let { it != null && it != body.device }) return fail(session, CollaborationError.INCONSISTENT_KEYS, by = sender)
        val new = session.copy(
            // Only someone who has agreed sends this, and that message may still be on its way.
            accepted = session.accepted + sender,
            devices = session.devices + (sender to body.device),
            letters = session.letters + listOfNotNull(body.letter?.let { SetupLetter(id, sender, it) }),
        )
        return with(new).advance(session.id)
    }

    private fun Snapshot.fail(session: CollaborationSession, error: CollaborationError, by: ParticipantId? = null, reason: String? = null) =
        end(session, FAILED, by, error, reason).tellOthers(session, ERROR, Fault(error))

    private fun Snapshot.advance(id: SessionId): Snapshot {
        val session = session(id) ?: return this
        val everyone = session.terms.participants.toSet()
        return when (session.state) {
            INVITING, AWAITING_PARTICIPANTS -> if (session.accepted == everyone) with(session.copy(state = IN_PROGRESS)) else this
            IN_PROGRESS -> if (session.ready == everyone) with(session.copy(state = COMPLETED, completedAt = clock())) else this
            else -> this
        }
    }

    /** What was still going to be sent about the session no longer matters, except confirmations. */
    private fun Snapshot.end(
        session: CollaborationSession, state: CollaborationState, by: ParticipantId?, error: CollaborationError? = null, reason: String? = null,
    ) = copy(outbox = outbox.filter { it.session != session.id || it.type == ACKNOWLEDGEMENT })
        .with(session.copy(state = state, endedBy = by, error = error, reason = reason, letters = emptyList()))

    private fun CollaborationSession.withBroadcast(txid: String, by: ParticipantId) =
        copy(broadcasts = broadcasts.entries.toList().takeLast(MAX_BROADCASTS).associate { it.toPair() } + (txid to by))

    /** Only its owner can say whether a new key is really [sender]'s, so it waits for that. */
    private fun CollaborationSession.withPhone(sender: ParticipantId, body: PhoneKey) = copy(
        newPhones = if (body.device == devices[sender]) newPhones - sender else newPhones + (sender to body.device),
        awaiting = if (body.accepts != null && body.accepts == devices[self]) awaiting - sender else awaiting,
    )

    private fun Snapshot.session(id: SessionId) = sessions.find { it.id == id }

    private fun Snapshot.with(session: CollaborationSession) = copy(sessions = sessions.filter { it.id != session.id } + session)

    private inline fun <reified T> Snapshot.tellOthers(session: CollaborationSession, type: CollaborationMessageType, body: T) =
        copy(outbox = outbox + session.others.map { outgoing(session.id, it, type, body) })

    private inline fun <reified T> outgoing(session: SessionId, recipient: ParticipantId, type: CollaborationMessageType, body: T) =
        outgoing(session, recipient, type, network, body)

    private fun Snapshot.confirm(sender: ParticipantId, message: TransportMessage): Snapshot {
        val payload = Envelope.of(ACKNOWLEDGEMENT, network, Acknowledgement(message.id)).encode().decodeToString()
        val isWaiting = outbox.any { it.type == ACKNOWLEDGEMENT && it.recipient == sender && it.payload == payload }
        return copy(
            outbox = if (isWaiting) outbox else outbox + Outgoing(MessageId.random(), message.sessionId, sender, ACKNOWLEDGEMENT, payload),
            seen = seen + (message.sessionId to (seen[message.sessionId].orEmpty() + message.id).toList().takeLast(MAX_SEEN).toSet()),
        )
    }

    private fun Long.after(duration: Duration) = this + duration.inWholeMilliseconds

    companion object {
        /** Longer than anyone waits with the app open. */
        val MAX_LIFETIME = 24.hours

        /** How far apart two phones' clocks may be. */
        private val CLOCK_DIFFERENCE = 10.minutes
        private const val MAX_UNANSWERED = 20

        /** For the phones to finish once people have compared the code, and to confirm the last messages after that. */
        private val TIME_TO_FINISH = 24.hours

        private const val MAX_BROADCASTS = 1000
        private val TXID = Regex("[0-9a-f]{64}")

        /**
         * A wallet's session can last for years. A relay forgets a message within minutes, and acting on one of these
         * twice changes nothing, so the newest are enough.
         */
        private const val MAX_SEEN = 1000

        /** From one person, that the wallet library hasn't taken yet. */
        private const val MAX_WAITING_LETTERS = 20

        /** After 30, 60, and then every 90 seconds. Soroban keeps a message for 3 minutes. */
        private val RESEND_AFTER = 30.seconds
        private val RETRY_AFTER = 10.seconds
        private val MAX_PAUSE = 30.seconds
        private val NOTHING = emptyMap<String, String>()
    }
}
