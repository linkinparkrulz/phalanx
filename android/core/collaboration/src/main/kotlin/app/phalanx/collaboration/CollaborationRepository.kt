package app.phalanx.collaboration

import kotlinx.serialization.Serializable

/** Everything needed to carry on after a restart. It is saved as one piece, so that it can't be half right. */
@Serializable
data class Snapshot(
    val sessions: List<CollaborationSession> = emptyList(),
    val outbox: List<Outgoing> = emptyList(),
    /** Messages already acted on, by session. */
    val seen: Map<SessionId, Set<MessageId>> = emptyMap(),
)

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
