package app.phalanx.dojo

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

/** A testnet Dojo whose owner signed its pairing details. */
class Listing(
    /** Proven by the signature. Everything below comes from the directory, which could be wrong about it. */
    val ownerCode: String,
    val pairing: Pairing,
    val name: String?,
    val country: String?,
    val isUp: Boolean,
)

class Listings(
    val testnet: List<Listing>,
    val mainnetCount: Int,
    /** Without a valid signature by their owner. */
    val refusedCount: Int,
    private val sharedNames: Set<String> = emptySet(),
) {
    /** Names aren't signed, so anyone can list a Dojo under a name that somebody else already uses. */
    fun isNameShared(listing: Listing) = listing.name?.lowercase() in sharedNames

    internal companion object {
        fun sharedNames(listings: List<Listing>) = listings.filter { it.name != null }
            .groupBy({ it.name!!.lowercase() }, { it.ownerCode })
            .filterValues { it.toSet().size > 1 }
            .keys
    }
}

/**
 * The public list of Dojos that people share. The checks are adapted from Sentinel's (public domain), which follow Dojo
 * Bay's own: the directory must prove that its known operator runs it, and every Dojo's owner must have signed the
 * pairing details. Only the signed copy of those details is used.
 *
 * The signatures carry no date, so a directory could still offer details that the owner has since replaced.
 */
class DojoBay internal constructor(private val url: HttpUrl, private val operator: String, tor: () -> InetSocketAddress?) {
    constructor(tor: Tor) : this(ADDRESS.toHttpUrl(), OPERATOR, tor::socks)

    private val http = OnionHttp(tor)

    fun close() = http.close()

    suspend fun list(): Listings {
        val statement = get("operator.json", 16 * 1024).require<Operator>()
        if (!isRunBy(operator, statement)) fail(Problem.UntrustedDirectory)
        return check(get("dojos.json", 1024 * 1024).require<Directory>())
    }

    private suspend fun get(file: String, maxBytes: Int) =
        // Dojo Bay can take a while, because it checks every Dojo before it answers.
        http.send(url.newBuilder().addPathSegment("data").addPathSegment(file).build(), maxBytes = maxBytes, timeout = 120.seconds)

    internal fun isRunBy(code: String, statement: Operator): Boolean {
        val block = SignedBlock.read(statement.verifySigned) ?: return false
        val address = trim(block.message.lineSequence().first())
        return address.trimEnd('/') == url.toString().trimEnd('/') &&
            OPERATOR_CODE.find(block.message)?.groupValues?.get(1) == code &&
            block.isFrom(code)
    }

    @Serializable
    internal class Operator(val verifySigned: String)

    @Serializable
    internal class Directory(val nodes: List<JsonElement>)

    @Serializable
    internal class Node(
        val name: String? = null,
        val country: String? = null,
        val status: String? = null,
        val paymentCode: String? = null,
        val signed: String? = null,
    )

    internal companion object {
        const val ADDRESS = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/"

        /** Who runs the directory at [ADDRESS], from Dojo Bay's source. */
        const val OPERATOR =
            "PM8TJfHaHuh5xgKoEbrkWaBtytb8qrRNYdmHzxiFcvacD6HpyyxvSV3VLKYsr6UvMxB4jvJP4xxNvCp2pRY3cJPNmLB2L8nYEttaFVszXSBjXNMy8cD9"

        private const val MAX_LISTINGS = 256

        // Dojo Bay checks signatures in JavaScript, where white space isn't quite what it is in Java.
        private const val SPACE = "\\t\\n\\u000B\\f\\r \\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF"
        private val OUTER_SPACE = Regex("^[$SPACE]+|[$SPACE]+$")
        private val OPERATOR_CODE = Regex("BIP47:[$SPACE]*(PM8T[1-9A-HJ-NP-Za-km-z]+)")
        private val OWNER = Regex("^([\\s\\S]*?)\\n[$SPACE]*BIP47:[$SPACE]*\\n?([^$SPACE]+)$")

        fun trim(text: String) = text.replace(OUTER_SPACE, "")

        fun check(directory: Directory): Listings {
            if (directory.nodes.size > MAX_LISTINGS) fail(Problem.BadAnswer)
            val nodes = directory.nodes.map {
                try {
                    check(json.decodeFromJsonElement<Node>(it))
                } catch (_: IllegalArgumentException) {
                    null
                }
            }
            val valid = nodes.filterNotNull()
            val (testnet, mainnet) = valid.partition { it.pairing.isForTestnet }
            return Listings(testnet.sortedByDescending { it.isUp }, mainnet.size, nodes.count { it == null }, Listings.sharedNames(valid))
        }

        /** Null unless the owner signed it. */
        fun check(node: Node): Listing? {
            val block = SignedBlock.read(node.signed) ?: return null
            val message = trim(block.message)
            val owner = OWNER.find(message)
            val code = owner?.groupValues?.get(2) ?: node.paymentCode ?: return null
            if (!SignedBlock(message, block.address, block.signature).isFrom(code)) return null
            val pairing = Pairing.read(owner?.groupValues?.get(1) ?: message) as? Pairing.Valid ?: return null
            return Listing(code, pairing.pairing, node.name.clean(), node.country.clean(), node.status == "active")
        }

        private fun String?.clean() = this?.filter { !it.isISOControl() && it.category != CharCategory.FORMAT }?.trim()?.take(40)?.ifEmpty { null }

        /** Dojos have a page name such as "test" for testnet. Only their first block tells which testnet: see [Dojo]. */
        private val Pairing.isForTestnet get() = url.pathSegments.any { it.startsWith("test") }
    }
}

/** A message, the address that signed it, and the signature, in the form that wallets export. */
internal class SignedBlock(val message: String, val address: String, val signature: String) {
    fun isFrom(code: String) = address in notificationAddresses(code) && isSignedBy(address, message, signature)

    companion object {
        /** The patterns below backtrack, so a long text would take a long time. Real ones are under 1,000 characters. */
        private const val MAX_CHARS = 4 * 1024
        private val MESSAGE = Regex("BEGIN BITCOIN SIGNED MESSAGE-----[ \\t]*\\n?([\\s\\S]*?)\\n-----BEGIN BITCOIN SIGNATURE")
        private val ADDRESS = Regex("Address:\\s*(\\S+)")
        private val SIGNATURE = Regex("\\n([A-Za-z0-9+/=]{80,})\\n*-----END BITCOIN SIGNATURE")

        fun read(text: String?): SignedBlock? {
            if (text == null || text.length > MAX_CHARS) return null
            val lines = text.replace("\r\n", "\n")
            val (message, address, signature) = listOf(MESSAGE, ADDRESS, SIGNATURE).map {
                it.find(lines)?.groupValues?.get(1) ?: return null
            }
            return SignedBlock(message.trimEnd('\n'), address, signature)
        }
    }
}
