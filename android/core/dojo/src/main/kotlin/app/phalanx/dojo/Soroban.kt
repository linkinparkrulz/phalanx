package app.phalanx.dojo

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class SorobanAddress private constructor(internal val url: HttpUrl, internal val announceKey: String?) {
    override fun equals(other: Any?) = other is SorobanAddress && other.url == url
    override fun hashCode() = url.hashCode()

    internal companion object {
        fun of(url: String, announceKey: String?) = onionUrl(url)?.let { SorobanAddress(it, announceKey) }

        /** Sorobans announce themselves without the page that takes requests. */
        fun announced(url: String) = onionUrl(url)?.let { SorobanAddress(it.newBuilder().encodedPath("/rpc").build(), null) }
    }
}

/** Whether a message left on one Dojo's Soroban arrives on another's. */
enum class Reach {
    Arrives,

    /** Soroban says "success" even when it is cut off from all others, so this is the only way to notice. */
    DoesNotArrive,

    /** It lists no others, or none of them answered. */
    NoOthers,
}

/**
 * A Dojo's Soroban: public notice boards, each with a name, whose notes disappear after some minutes. Anyone who knows a
 * board's name can read and delete its notes, and nothing confirms that a note arrived. So whatever uses this has to
 * encrypt, confirm and resend.
 */
class Soroban internal constructor(private val address: SorobanAddress, private val tor: () -> InetSocketAddress?) {
    constructor(address: SorobanAddress, tor: Tor) : this(address, tor::socks)

    private val http = OnionHttp(tor)

    /** How long a note stays. */
    enum class Keep(internal val mode: String) { OneMinute("short"), ThreeMinutes("normal"), FiveMinutes("long") }

    fun close() = http.close()

    suspend fun read(board: String): List<String> = call<Notes>("directory.List", Note(board)).entries.orEmpty()

    suspend fun post(board: String, note: String, keep: Keep = Keep.ThreeMinutes) {
        if (call<Done>("directory.Add", Note(board, note, keep.mode)).status != "success") fail(Problem.BadAnswer)
    }

    /** Posts a random note on a random board and reads it back. */
    suspend fun check() {
        val (board, note) = randomHex(32) to randomHex(32)
        post(board, note, Keep.OneMinute)
        if (note !in read(board)) fail(Problem.BadAnswer)
    }

    /**
     * Posts a random note here and looks for it on the Sorobans that this one lists. The list includes this one, under a
     * different address, so the note has to turn up at two of them.
     */
    suspend fun checkReach(patience: Duration = 60.seconds): Reach = coroutineScope {
        val nodes = announced().shuffled().take(NODES_TO_TRY)
        val (board, note) = randomHex(32) to randomHex(32)
        post(board, note)
        val answers = Channel<Boolean?>(Channel.UNLIMITED)
        val search = launch { for (node in nodes) launch { answers.send(arrives(node, board, note, patience)) } }
        var (arrived, answered) = 0 to 0
        for (i in nodes.indices) {
            val answer = answers.receive() ?: continue
            answered++
            if (answer) arrived++
            if (arrived == 2) break
        }
        search.cancel()
        when {
            arrived == 2 -> Reach.Arrives
            answered >= 2 -> Reach.DoesNotArrive
            else -> Reach.NoOthers
        }
    }

    /** Null if [node] doesn't answer at all. */
    private suspend fun arrives(node: SorobanAddress, board: String, note: String, patience: Duration): Boolean? {
        val soroban = Soroban(node, tor)
        var isThere: Boolean? = null
        try {
            withTimeoutOrNull(patience) {
                while (isThere != true) {
                    if (isThere == false) delay(3.seconds)
                    isThere = note in soroban.read(board)
                }
            }
        } catch (_: DojoException) {
            // What it last said counts.
        } finally {
            soroban.close()
        }
        return isThere
    }

    private suspend fun announced(): List<SorobanAddress> {
        val board = address.announceKey ?: return emptyList()
        return read(board).mapNotNull { decode<Announcement>(it) }.mapNotNull { SorobanAddress.announced(it.url) }.distinct()
    }

    private suspend inline fun <reified T : Any> call(method: String, note: Note): T {
        val body = json.encodeToString(Call.serializer(), Call(method, listOf(note))).toRequestBody(JSON)
        return http.send(address.url, body).require<Reply<T>>().result ?: fail(Problem.BadAnswer)
    }

    @Serializable
    private class Call(val method: String, val params: List<Note>, val jsonrpc: String = "2.0", val id: Int = 1)

    @Serializable
    private class Note(
        @SerialName("Name") val name: String,
        @SerialName("Entry") val entry: String? = null,
        @SerialName("Mode") val mode: String? = null,
    )

    @Serializable
    private class Reply<T>(val result: T? = null)

    @Serializable
    private class Notes(@SerialName("Entries") val entries: List<String>? = null)

    @Serializable
    private class Done(@SerialName("Status") val status: String)

    @Serializable
    private class Announcement(val url: String)

    private companion object {
        const val NODES_TO_TRY = 5
        val JSON = "application/json".toMediaType()
    }
}
