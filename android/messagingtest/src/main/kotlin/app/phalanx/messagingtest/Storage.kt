package app.phalanx.messagingtest

import app.phalanx.backup.BackupProblem
import app.phalanx.backup.WalletBackup
import app.phalanx.backup.phones
import app.phalanx.collaboration.CollaborationRepository
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.Snapshot
import app.phalanx.collaboration.WalletTerms
import app.phalanx.dojo.PayNymProfile
import app.phalanx.dojo.SorobanRelay
import app.phalanx.proposals.Reach
import app.phalanx.soroban.PayNymIdentity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.util.Base64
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
            // Only the directory gives out names with a plus. Nobody can call themselves by one.
            val isValid = card.kind == KIND && !card.name.startsWith("+") && WalletTerms.isNameValid(card.name) && PayNymIdentity.isPaymentCode(card.code)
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
    /**
     * A Soroban on Dojo Bay where I look too, because none of mine is there. Someone who only knows my PayNym leaves an
     * invitation at each of those. Not in a backup, because another one is as good.
     */
    val meeting: String? = null,
    /** My Dojo shares no Soroban, so [relay] is somebody else's. */
    val isRelayBorrowed: Boolean = false,
    /** I switched it off. Otherwise the app listens whenever it runs. */
    val isListeningOff: Boolean = false,
    val people: List<Card> = emptyList(),
    /** Whom my PayNym followed when the directory last said. Not in a backup, because the directory keeps it. */
    val follows: List<Card> = emptyList(),
    /** Pairing details of the Dojo that looks up coins and sends payments. */
    val dojo: String? = null,
    /** From the last backup, so that the next one needs no password. It can't open any. */
    val lock: Lock? = null,
    /** When the last backup was saved. */
    val savedAt: Long? = null,
    /** The wallets in it, by session, with [phones] as they were. */
    val saved: Map<String, String> = emptyMap(),
    /** How far the addresses of each wallet are in use, by session. */
    val reached: Map<String, Reached> = emptyMap(),
) {
    @Serializable
    data class Lock(val publicKey: String, val lockedKey: String)

    @Serializable
    data class Reached(val receive: Int, val change: Int) {
        val reach get() = Reach(receive.toUInt(), change.toUInt())
    }

    fun reach(id: SessionId) = reached[id.value]?.reach ?: Reach()

    /** Everywhere that I look for invitations. */
    val inboxes get() = (listOfNotNull(relay) + earlierRelays + listOfNotNull(meeting)).distinct()

    /** Looks for invitations at [new] from now on, and for a while at the last few places too. */
    fun lookingAt(new: String, isBorrowed: Boolean) =
        if (new == relay) copy(isRelayBorrowed = isBorrowed)
        else copy(relay = new, isRelayBorrowed = isBorrowed, earlierRelays = (listOfNotNull(relay) + earlierRelays - new).distinct().take(3))

    override fun toString() = "Profile"
}

/** What a backup of this test app holds. The finished wallet's will hold recovery words in place of [identity]. */
@Serializable
class BackupContents(
    val created: Long,
    val app: String,
    val network: String,
    val identity: Identity,
    val people: List<Card>,
    /** Pairing details. */
    val dojo: String?,
    val relay: String?,
    val earlierRelays: List<String>,
    val isRelayBorrowed: Boolean,
    val wallets: List<WalletBackup>,
) {
    /** This test app's throwaway payment code comes from [entropy]. */
    @Serializable
    class Identity(val name: String, val entropy: String)

    override fun toString() = "BackupContents"

    fun write() = Json.encodeToString(serializer(), this)

    companion object {
        private val format = Json { ignoreUnknownKeys = true }

        fun read(text: String): BackupContents = try {
            format.decodeFromString(serializer(), text)
        } catch (_: IllegalArgumentException) {
            throw BackupProblem("This version of the app can't read what is in the backup.")
        }
    }
}

/** What the PayNym directory said about someone, so that it isn't asked again. */
@Serializable
private class SavedPayNym(val name: String?, val picture: String?)

class Storage(folder: File, key: () -> SecretKey) {
    private val profile = SecretFile(File(folder, "profile"), key)
    private val payNyms = SecretFile(File(folder, "paynyms"), key)
    private val sessions = SecretFile(File(folder, "sessions"), key)

    suspend fun loadProfile() = profile.read(Profile.serializer())

    suspend fun saveProfile(new: Profile) = withContext(Dispatchers.IO) { profile.save(Json.encodeToString(Profile.serializer(), new)) }

    /** By payment code. Nothing is lost if this can't be read, because the directory can be asked again. */
    suspend fun loadPayNyms(): Map<String, PayNymProfile> = try {
        payNyms.read(SAVED_PAYNYMS).orEmpty().mapValues { (_, saved) -> PayNymProfile(saved.name, saved.picture?.let(Base64.getDecoder()::decode)) }
    } catch (_: IOException) {
        emptyMap()
    } catch (_: IllegalArgumentException) {
        emptyMap()
    }

    suspend fun savePayNyms(all: Map<String, PayNymProfile>) = withContext(Dispatchers.IO) {
        val saved = all.mapValues { (_, one) -> SavedPayNym(one.name, one.picture?.let(Base64.getEncoder()::encodeToString)) }
        payNyms.save(Json.encodeToString(SAVED_PAYNYMS, saved))
    }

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

    private companion object {
        val SAVED_PAYNYMS = MapSerializer(String.serializer(), SavedPayNym.serializer())
    }
}
