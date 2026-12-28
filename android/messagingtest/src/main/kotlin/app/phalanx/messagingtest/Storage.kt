package app.phalanx.messagingtest

import app.phalanx.collaboration.CollaborationRepository
import app.phalanx.collaboration.Snapshot
import app.phalanx.collaboration.WalletTerms
import app.phalanx.dojo.SorobanRelay
import app.phalanx.soroban.PayNymIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import javax.crypto.SecretKey

/** What people send each other once, over any channel they trust. Nothing in it is secret. */
@Serializable
data class Card(
    /** Chosen by that person, and proves nothing. */
    val name: String,
    val code: String,
    /** The Soroban where they look for invitations. Older apps could leave it out. */
    val relay: String? = null,
    val kind: String = KIND,
) {
    fun write() = Json.encodeToString(serializer(), this)

    companion object {
        private const val KIND = "phalanx-test-card"
        private val format = Json { ignoreUnknownKeys = true }

        /** Finds the card in [text], which may have other words around it. Null if there is no valid one. */
        fun read(text: String): Card? {
            val part = text.substring(text.indexOf('{').coerceAtLeast(0), text.lastIndexOf('}') + 1).ifEmpty { return null }
            val card = try {
                format.decodeFromString(serializer(), part)
            } catch (_: IllegalArgumentException) {
                return null
            }
            val isValid = card.kind == KIND && WalletTerms.isNameValid(card.name) && PayNymIdentity.isPaymentCode(card.code)
            return card.takeIf { isValid }?.copy(relay = card.relay?.let(SorobanRelay::address)?.let(SorobanRelay::text))
        }
    }
}

@Serializable
data class Profile(
    /** Of a disposable test identity, so never of a wallet. */
    val entropy: String,
    val name: String,
    /** The Soroban where I look for invitations, and where the wallets that I start leave their messages. */
    val relay: String? = null,
    /** Where I looked before. Others may still have a card that says so. */
    val earlierRelays: List<String> = emptyList(),
    /** My Dojo shares no Soroban, so [relay] is somebody else's. */
    val isRelayBorrowed: Boolean = false,
    /** I switched it off. Otherwise the app listens whenever it runs. */
    val isListeningOff: Boolean = false,
    val people: List<Card> = emptyList(),
    /** Pairing details of the Dojo that looks up coins and sends payments. */
    val dojo: String? = null,
) {
    /** Looks for invitations at [new] from now on, and for a while at the last few places too. */
    fun lookingAt(new: String, isBorrowed: Boolean) =
        if (new == relay) copy(isRelayBorrowed = isBorrowed)
        else copy(relay = new, isRelayBorrowed = isBorrowed, earlierRelays = (listOfNotNull(relay) + earlierRelays - new).distinct().take(3))

    override fun toString() = "Profile"
}

class Storage(folder: File, key: () -> SecretKey) {
    private val profile = SecretFile(File(folder, "profile"), key)
    private val sessions = SecretFile(File(folder, "sessions"), key)

    suspend fun loadProfile() = profile.read(Profile.serializer())

    suspend fun saveProfile(new: Profile) = withContext(Dispatchers.IO) { profile.save(Json.encodeToString(Profile.serializer(), new)) }

    val repository = object : CollaborationRepository {
        override suspend fun load() = sessions.read(Snapshot.serializer()) ?: Snapshot()

        override suspend fun save(snapshot: Snapshot) = withContext(Dispatchers.IO) {
            sessions.save(Json.encodeToString(Snapshot.serializer(), snapshot))
        }
    }

    /** An earlier version saved things that this one doesn't know. */
    private val format = Json { ignoreUnknownKeys = true }

    private suspend fun <T> SecretFile.read(type: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        try {
            load()?.let { format.decodeFromString(type, it) }
        } catch (e: SerializationException) {
            throw IOException("Saved by another version", e)
        }
    }
}
