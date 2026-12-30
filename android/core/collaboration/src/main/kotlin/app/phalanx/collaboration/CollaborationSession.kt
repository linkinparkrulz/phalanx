package app.phalanx.collaboration

import kotlinx.serialization.Serializable

@Serializable
enum class CollaborationSessionType { WALLET_CREATION }

/**
 * How far a session is on this phone. It describes the app, not cryptography: it never says whether a signing step is
 * safe to repeat.
 */
@Serializable
enum class CollaborationState {
    /** I invited people, and the relay hasn't taken all invitations yet. */
    INVITING,

    /** I was invited and haven't answered. */
    AWAITING_REVIEW,

    /** I agreed, and others still have to. */
    AWAITING_PARTICIPANTS,

    /** Everybody agreed to the same terms, and the phones are making the wallet together. */
    IN_PROGRESS,

    /** Everybody has the same wallet, and said so. */
    COMPLETED,
    CANCELLED,
    DECLINED,
    EXPIRED,
    FAILED,
    ;

    val isOver get() = this in setOf(COMPLETED, CANCELLED, DECLINED, EXPIRED, FAILED)
}

@Serializable
enum class CollaborationError {
    /** Two people were shown different terms. */
    INCONSISTENT_TERMS,

    /** One person sent two different keys. */
    INCONSISTENT_KEYS,

    /** Someone's wallet library couldn't go on. */
    SETUP_FAILED,

    /** Someone saw another code than the others. */
    DIFFERENT_CODE,

    /** Two people ended up with different wallets. */
    DIFFERENT_WALLET,
}

/** What someone's wallet library says to mine, first to make the wallet and later about payments. Kept until mine has taken it. */
@Serializable
data class SetupLetter(
    val id: MessageId,
    val from: ParticipantId,
    /** In base64. */
    val content: String,
)

@Serializable
data class CollaborationSession(
    val id: SessionId,
    val type: CollaborationSessionType,
    val state: CollaborationState,
    val self: ParticipantId,
    val terms: WalletTerms,
    /** Who agreed to exactly these terms. */
    val accepted: Set<ParticipantId> = emptySet(),
    /** Whose phone has confirmed my invitation, whether or not they have answered it. */
    val reached: Set<ParticipantId> = emptySet(),
    /** Everyone's public key for this wallet, as they told me directly. */
    val devices: Map<ParticipantId, String> = emptyMap(),
    /** In the order they arrived. */
    val letters: List<SetupLetter> = emptyList(),
    /** I compared the code with the others. From then on the wallet can come into being. */
    val isCodeConfirmed: Boolean = false,
    /** The hash of the finished wallet, from everyone who has one. */
    val wallets: Map<ParticipantId, String> = emptyMap(),
    val completedAt: Long? = null,
    /** Payments that were sent, by transaction ID, with whoever said so first. Only the network can prove it. */
    val broadcasts: Map<String, ParticipantId> = emptyMap(),
    /** Keys of new phones that people say they have come back on, until I accept them. Until then I use their old one in [devices]. */
    val newPhones: Map<ParticipantId, String> = emptyMap(),
    /** This phone came back from a backup, and these people haven't accepted it yet. */
    val awaiting: Set<ParticipantId> = emptySet(),
    /** Who declined, cancelled or reported the error. */
    val endedBy: ParticipantId? = null,
    val error: CollaborationError? = null,
    /** More about the error, from this phone's wallet library. Others don't get it. */
    val reason: String? = null,
    /** Hidden here, but kept until it expires, so that a late copy of the invitation can't bring it back. */
    val isDismissed: Boolean = false,
) {
    val initiator get() = terms.participants.first()
    val others get() = terms.participants.filter { it != self }

    /** Whom I invited, and whose phone hasn't said anything yet. */
    val unreached get() = if (initiator != self || state != CollaborationState.INVITING && state != CollaborationState.AWAITING_PARTICIPANTS) emptyList()
    else others.filter { it !in reached && it !in accepted }
    val fingerprint get() = terms.fingerprint(id)

    /** Whose wallet is finished. */
    val ready get() = wallets.keys

    /**
     * Once this phone has said that its wallet is ready, others may already use the wallet. So it can't take that back,
     * and its share has to be kept, whatever anyone says later.
     */
    val isReady get() = self in ready

    /** Their phone and mine don't both know each other's newest key, so they can't approve a payment together. */
    fun isApart(person: ParticipantId) = person in awaiting || person in newPhones

    /** The wallet is finished on every phone, so it can pay. */
    val canPay get() = state == CollaborationState.COMPLETED && isReady && !isDismissed

    val canCancel get() = !isReady &&
        state in setOf(CollaborationState.INVITING, CollaborationState.AWAITING_PARTICIPANTS, CollaborationState.IN_PROGRESS)
}
