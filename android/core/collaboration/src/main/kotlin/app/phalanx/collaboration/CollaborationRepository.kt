package app.phalanx.collaboration

import app.phalanx.collaboration.CollaborationMessageType.PHONE
import app.phalanx.collaboration.CollaborationMessageType.WALLET_READY
import kotlinx.serialization.Serializable

/** Everything needed to carry on after a restart. It is saved as one piece, so that it can't be half right. */
@Serializable
data class Snapshot(
    val sessions: List<CollaborationSession> = emptyList(),
    val outbox: List<Outgoing> = emptyList(),
    /** Messages already acted on, by session. */
    val seen: Map<SessionId, Set<MessageId>> = emptyMap(),
) {
    companion object {
        /**
         * Finished wallets that came back from a backup, on a phone with new keys. Everyone is told the new key, and has to
         * accept it. They also hear once more that this phone's wallet is ready, in case the lost one never got to say so.
         */
        fun restored(wallets: List<RestoredWallet>, self: ParticipantId, now: Long) = Snapshot(
            sessions = wallets.map { it.session(self, now) },
            outbox = wallets.flatMap { wallet ->
                val session = wallet.session(self, now)
                session.others.flatMap { person ->
                    listOf(
                        outgoing(wallet.id, person, WALLET_READY, wallet.terms.network, Ready(session.fingerprint, wallet.hash)),
                        outgoing(wallet.id, person, PHONE, wallet.terms.network, PhoneKey(session.fingerprint, wallet.devices.getValue(self))),
                    )
                }
            },
        )
    }
}

/** [devices] has everyone's key: this phone's new one, and the others' as they were when the backup was made. */
data class RestoredWallet(val id: SessionId, val terms: WalletTerms, val devices: Map<ParticipantId, String>, val hash: String) {
    internal fun session(self: ParticipantId, now: Long): CollaborationSession {
        val everyone = terms.participants.toSet()
        require(self in everyone && devices.keys == everyone)
        return CollaborationSession(
            id, CollaborationSessionType.WALLET_CREATION, CollaborationState.COMPLETED, self, terms, everyone, devices = devices, isCodeConfirmed = true,
            wallets = everyone.associateWith { hash }, completedAt = now, awaiting = everyone - self,
        )
    }
}

internal inline fun <reified T> outgoing(session: SessionId, recipient: ParticipantId, type: CollaborationMessageType, network: String, body: T) =
    Outgoing(MessageId.random(), session, recipient, type, Envelope.of(type, network, body).encode().decodeToString())

/** A message that its recipient hasn't confirmed yet. */
@Serializable
data class Outgoing(
    val id: MessageId,
    val session: SessionId,
    val recipient: ParticipantId,
    val type: CollaborationMessageType,
    val payload: String,
    /** Replaced by the next one. */
    val isLetter: Boolean = false,
    /** Where to leave an invitation. Everything else goes to the session's relay. */
    val relay: String? = null,
    val timesSent: Int = 0,
    val dueAt: Long = 0,
)

/** Keeps the [Snapshot]. [save] has to replace the old one completely or not at all. */
interface CollaborationRepository {
    suspend fun load(): Snapshot
    suspend fun save(snapshot: Snapshot)
}
