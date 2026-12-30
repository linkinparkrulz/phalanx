package app.phalanx.collaboration

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import java.security.MessageDigest

/** The messages of the Phalanx Collaboration Protocol, version 2. The rest of the planned ones are in docs/messaging.md. */
@Serializable
enum class CollaborationMessageType {
    INVITATION,
    INVITATION_ACCEPTED,
    INVITATION_DECLINED,
    SESSION_CANCELLED,

    /** Carries the sender's device key, and what their wallet library says to the recipient's. */
    WALLET_SETUP,

    /** The sender's share is saved, and their wallet can be used. */
    WALLET_READY,

    /** What the sender's wallet library says to the recipient's about payments, once the wallet is finished. */
    SIGNING,

    /** The sender's Dojo took a payment, so it is on its way to the network. */
    TRANSACTION_BROADCAST,

    /** The sender's key for this wallet, after they came back on a new phone, and whether they have accepted mine. */
    PHONE,
    ERROR,
    ACKNOWLEDGEMENT,
}

/** What everybody has to agree on before a wallet is made. The first participant is the one who invites. */
@Serializable
data class WalletTerms(
    val walletName: String,
    val threshold: Int,
    val participants: List<ParticipantId>,
    val network: String,
    val createdAt: Long,
    val expiresAt: Long,
    /**
     * The relay where everyone leaves this session's messages. Null in sessions from before it was named. It isn't in the
     * [fingerprint]: people who were told different ones never hear from each other, so nothing comes of it.
     */
    val relay: String? = null,
) {
    /**
     * A hash of these terms and the session. People confirm by sending it to everyone, so if two of them were shown
     * different terms, somebody notices. Every part starts with its length, so no two terms can give the same text.
     */
    fun fingerprint(session: SessionId): String {
        val parts = listOf("phalanx-wallet-terms-1", session.value, network, walletName, "$threshold", "$createdAt", "$expiresAt") +
            participants.map { it.value }
        val text = parts.joinToString("") { "${it.encodeToByteArray().size}:$it" }
        return MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).toHex()
    }

    fun problem(): Problem? = when {
        !isNameValid(walletName) -> Problem.NAME
        participants.distinct().size != participants.size -> Problem.PEOPLE
        (threshold to participants.size) !in SIZES -> Problem.SIZE
        else -> null
    }

    enum class Problem { NAME, PEOPLE, SIZE }

    companion object {
        const val MAX_NAME_LENGTH = 40

        /** Threshold and number of people, from the wallet's plan. */
        val SIZES = listOf(2 to 2, 2 to 3, 3 to 5)

        /** Hidden characters could make two names look the same. */
        fun isNameValid(name: String) = name.isNotBlank() && name.length <= MAX_NAME_LENGTH && name == name.trim() &&
            name.none { it.isISOControl() || it.category == CharCategory.FORMAT || it.category == CharCategory.LINE_SEPARATOR }
    }
}

@Serializable
internal class Agreement(val fingerprint: String)

@Serializable
internal class Setup(
    val fingerprint: String,
    /** The sender's public key for this wallet. Always the same one. */
    val device: String,
    /** In base64. The first message has none. */
    val letter: String? = null,
)

@Serializable
internal class Ready(
    val fingerprint: String,
    /** A hash of the wallet's public descriptors, so that everybody can tell they have the same wallet. */
    val wallet: String,
)

@Serializable
internal class Signing(
    val fingerprint: String,
    /** In base64. */
    val letter: String,
)

@Serializable
internal class Broadcast(val fingerprint: String, val txid: String)

@Serializable
internal class PhoneKey(
    val fingerprint: String,
    /** The sender's public key for this wallet. */
    val device: String,
    /** The recipient's new key, if the sender has accepted it. */
    val accepts: String? = null,
)

@Serializable
internal class Acknowledgement(val messageId: MessageId)

@Serializable
internal class Fault(val code: CollaborationError)

/** What goes into a transport's payload. The sender, session and message ID are the transport's to prove. */
@Serializable
internal class Envelope(
    val protocol: String,
    val version: Int,
    val type: CollaborationMessageType,
    val network: String,
    val payload: JsonObject,
) {
    fun encode() = format.encodeToString(serializer(), this).encodeToByteArray()

    inline fun <reified T> read(): T? = quietly { format.decodeFromJsonElement<T>(payload) }

    companion object {
        const val PROTOCOL = "phalanx"
        /**
         * In version 1, WALLET_READY only meant that everybody had accepted. The two can't share a session, so each
         * ignores the other's invitations.
         */
        const val VERSION = 2
        private const val MAX_BYTES = 64 * 1024

        val format = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        inline fun <reified T> of(type: CollaborationMessageType, network: String, body: T) =
            Envelope(PROTOCOL, VERSION, type, network, format.encodeToJsonElement(body) as JsonObject)

        fun of(type: CollaborationMessageType, network: String) = Envelope(PROTOCOL, VERSION, type, network, JsonObject(emptyMap()))

        /** Null for anything this version doesn't understand. */
        fun decode(bytes: ByteArray): Envelope? {
            if (bytes.size > MAX_BYTES) return null
            return quietly { format.decodeFromString(serializer(), bytes.decodeToString()) }
                ?.takeIf { it.protocol == PROTOCOL && it.version == VERSION }
        }

        inline fun <T> quietly(read: () -> T): T? = try {
            read()
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: StackOverflowError) {
            null
        }
    }
}
