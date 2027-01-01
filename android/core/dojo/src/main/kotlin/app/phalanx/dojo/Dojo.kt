package app.phalanx.dojo

import fr.acinq.bitcoin.Bitcoin
import fr.acinq.bitcoin.Block
import fr.acinq.bitcoin.Transaction
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.RequestBody
import java.net.InetSocketAddress
import kotlin.math.ceil
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A Bitcoin network, known by its first block. */
internal class Chain(val title: String, val genesis: String) {
    companion object {
        val Testnet4 = Chain("testnet4", Block.Testnet4GenesisBlock.blockId.toString())
        val Others = listOf(
            Chain("mainnet", Block.LivenetGenesisBlock.blockId.toString()),
            Chain("testnet3, the older test network", Block.Testnet3GenesisBlock.blockId.toString()),
        )
    }
}

class DojoStatus(
    val version: String?,
    val blockHeight: Int,
    /** When the newest block was made, in seconds since 1970. */
    val blockTime: Long,
    /** Null when the owner doesn't share the Dojo's Soroban. */
    val soroban: SorobanAddress?,
)

class Coin(val txid: String, val output: Int, val sats: Long, val confirmations: Int)

/** What one transaction did to one address. [sats] is negative if it spent more there than it paid. */
class Movement(
    val txid: String,
    val sats: Long,
    /** In seconds since 1970: when its block was made, or when the Dojo first saw it. */
    val time: Long,
    /** Null until it is in a block. */
    val block: Int?,
    /** The transactions whose coins it spent there. */
    val spends: Set<String> = emptySet(),
)

sealed interface AddressReport {
    val address: String

    /** A Dojo only lists its newest transactions, so there can be fewer [movements] than [transactions]. */
    class Used(override val address: String, val sats: Long, val transactions: Int, val coins: List<Coin>, val movements: List<Movement> = emptyList()) : AddressReport

    /** The Dojo's index has looked and found nothing. */
    class NeverUsed(override val address: String) : AddressReport

    /**
     * The Dojo couldn't tell. It says "0" in this case too, so this must never be shown as an empty balance. If [isPaid], its
     * index knows of payments that the Dojo itself hasn't loaded.
     */
    class Unknown(override val address: String, val isPaid: Boolean) : AddressReport
}

/**
 * One Dojo, reached through Tor. It only ever talks to the address it was paired with. Nothing about a wallet is sent
 * before the Dojo has shown that it is on testnet4.
 */
class Dojo internal constructor(
    private val pairing: Pairing,
    private val chain: Chain,
    tor: () -> InetSocketAddress?,
    private val loading: Duration = 2.seconds,
) {
    constructor(pairing: Pairing, tor: Tor) : this(pairing, Chain.Testnet4, tor::socks)

    private val http = OnionHttp(tor)
    private val lock = Mutex()
    private var token: String? = null
    private var isChecked = false

    fun close() = http.close()

    /** Signs in, then checks the network, the newest block and what the Dojo offers. */
    suspend fun connect(): DojoStatus {
        isChecked = false
        checkNetwork()
        val latest = ask("latest-block")
        val block = latest.require<LatestBlock>()
        val soroban = ask("support", "services").require<Services>().services.firstNotNullOfOrNull { it.soroban() }
        return DojoStatus(
            latest.version,
            block.height ?: fail(Problem.UnknownNetwork),
            block.time ?: fail(Problem.BadAnswer),
            soroban,
        )
    }

    /**
     * Whether the Dojo's index answers, and rightly. A Dojo can be up to date with the blocks and still not find coins: on
     * 2026-12-28 that happened to each of the four public testnet Dojos at some time. This asks about a payment that everybody can see and
     * that has nothing to do with a wallet.
     */
    suspend fun findsCoins(): Boolean {
        checkNetwork()
        return try {
            seen(listOf(KNOWN_PAYMENT), 30.seconds)[KNOWN_PAYMENT] == true
        } catch (e: DojoException) {
            // It answered just before, so it is the index that takes too long.
            if (e.problem == Problem.TimedOut) false else throw e
        }
    }

    /** Finds what was paid to [addresses]. The Dojo starts watching them, so its owner can see them. */
    suspend fun lookUp(addresses: List<String>): List<AddressReport> {
        checkNetwork()
        return addresses.map { address(it) ?: throw IllegalArgumentException("Not a testnet address") }.distinct()
            .chunked(ADDRESSES_AT_ONCE).flatMap { some ->
                // A new payment is in the index at once, but a Dojo loads it up to 2 seconds later.
                var reports = lookUpSome(some)
                repeat(LOADING_LOOKS) {
                    if (reports.any { it is AddressReport.Unknown && it.isPaid }) {
                        delay(loading)
                        reports = lookUpSome(some)
                    }
                }
                reports
            }
    }

    private suspend fun lookUpSome(addresses: List<String>): List<AddressReport> {
        // In a form, because the Dojo writes the addresses of its pages to its log.
        val wallet = ask("wallet", form = "active" to addresses.joinToString("|")).require<Wallet>()
        val found = wallet.addresses.associateBy { it.address }
        val quiet = addresses.filter { found[it]?.transactions == 0 }
        val seen = if (quiet.isEmpty()) emptyMap() else seen(quiet)
        return addresses.map { address ->
            val entry = found[address]
            when {
                entry != null && entry.transactions > 0 -> {
                    val coins = wallet.coins.filter { it.address == address }
                        .map { Coin(it.txid, it.output, it.sats, it.confirmations) }
                    AddressReport.Used(address, entry.sats, entry.transactions, coins, wallet.transactions.mapNotNull { it.at(address) })
                }
                seen[address] == false -> AddressReport.NeverUsed(address)
                else -> AddressReport.Unknown(address, isPaid = seen[address] == true)
            }
        }
    }

    /**
     * What the Dojo's index knows. When the index is down, /wallet reports a balance of 0 and no error, but this leaves
     * the address out. It is a page address and so gets logged, but only for addresses that the Dojo was just given.
     */
    private suspend fun seen(addresses: List<String>, timeout: Duration = 60.seconds): Map<String, Boolean> {
        val answer = ask("seen", query = "addresses" to addresses.joinToString("|"), timeout = timeout)
        return if (answer.isOk) answer.read<Map<String, Boolean>>().orEmpty() else emptyMap()
    }

    /** What Bitcoin Core expects a payment to need to get into one of the next 6 blocks, in sats per virtual byte. At least 1. */
    suspend fun feeRate(): Long {
        val rate = ask("fees").require<Map<String, Double?>>()["6"] ?: return 1
        return if (rate.isFinite()) ceil(rate).toLong().coerceAtLeast(1) else 1
    }

    /** Sends a signed transaction and returns its ID. Sending the same one twice is harmless. */
    suspend fun broadcast(transaction: SignedTransaction): String {
        checkNetwork()
        val answer = try {
            ask("pushtx", "", form = "tx" to transaction.hex)
        } catch (e: DojoException) {
            fail(if (e.problem == Problem.TimedOut || e.problem == Problem.Unreachable) Problem.MaybeSent else e.problem)
        }
        if (answer.isOk) {
            if (answer.read<Pushed>()?.data != transaction.txid) fail(Problem.BadAnswer)
            return transaction.txid
        }
        val error = answer.read<Failure>()?.error ?: fail(Problem.ServerError(answer.code))
        // Bitcoin's own code for a transaction that is already in a block.
        if (((error as? JsonObject)?.get("code") as? JsonPrimitive)?.intOrNull == -27) return transaction.txid
        val reason = (error as? JsonPrimitive ?: (error as? JsonObject)?.get("message") as? JsonPrimitive)?.contentOrNull
        fail(Problem.Refused(reason.orEmpty().filter { it in ' '..'~' }.take(200).ifEmpty { "no reason given" }))
    }

    /** The pairing's address often names the network, but only its first block proves it. */
    private suspend fun checkNetwork() {
        if (isChecked) return
        if (!has(chain)) {
            // A Dojo gives the same error for an unknown block and for a node that is down. Another first block settles it.
            val other = Chain.Others.firstOrNull { has(it) } ?: fail(Problem.UnknownNetwork)
            fail(Problem.WrongNetwork(other.title))
        }
        isChecked = true
    }

    private suspend fun has(chain: Chain): Boolean {
        val answer = ask("header", chain.genesis)
        return when (answer.code) {
            200 -> (answer.read<Header>() ?: fail(Problem.BadAnswer)).hash == chain.genesis
            400 -> if (answer.read<Failure>() == null) fail(Problem.BadAnswer) else false
            else -> fail(Problem.ServerError(answer.code))
        }
    }

    /** A signed-in request. Sign-ins expire after some minutes, so it signs in again once if the Dojo asks for that. */
    private suspend fun ask(
        vararg path: String,
        query: Pair<String, String>? = null,
        form: Pair<String, String>? = null,
        timeout: Duration = 60.seconds,
    ): Answer {
        val url = pairing.url.with(*path).newBuilder().apply { query?.let { addQueryParameter(it.first, it.second) } }.build()
        val body = form?.let { FormBody.Builder().add(it.first, it.second).build() }
        val current = lock.withLock { token ?: signIn() }
        val answer = http.send(url, body, current, timeout = timeout)
        if (answer.code != 401) return answer
        val renewed = lock.withLock { token.takeIf { it != current } ?: signIn() }
        return http.send(url, body, renewed, timeout = timeout).also { if (it.code == 401) fail(Problem.BadKey) }
    }

    private suspend fun signIn(): String {
        token = null
        val body: RequestBody = FormBody.Builder().add("apikey", pairing.apiKey).build()
        val answer = http.send(pairing.url.with("auth", "login"), body)
        if (answer.code == 401) fail(Problem.BadKey)
        val login = answer.require<Login>()
        return login.authorizations.accessToken.takeIf { TOKEN.matches(it) }?.also { token = it } ?: fail(Problem.BadAnswer)
    }

    private fun HttpUrl.with(vararg path: String) = newBuilder().apply { path.forEach(::addPathSegment) }.build()

    @Serializable
    private class Login(val authorizations: Authorizations)

    @Serializable
    private class Authorizations(@SerialName("access_token") val accessToken: String)

    @Serializable
    private class Header(val hash: String)

    @Serializable
    private class LatestBlock(val height: Int? = null, val time: Long? = null)

    @Serializable
    private class Failure(val error: JsonElement)

    @Serializable
    private class Pushed(val data: String)

    @Serializable
    private class Services(val services: List<Service>)

    @Serializable
    private class Service(val type: String? = null, val kind: String? = null, val url: String? = null, val keyAnnounce: String? = null) {
        fun soroban() = if (type == "soroban" && kind == "rpc" && url != null) SorobanAddress.of(url, keyAnnounce) else null
    }

    @Serializable
    private class Wallet(
        val addresses: List<Entry>,
        @SerialName("unspent_outputs") val coins: List<Unspent>,
        @SerialName("txs") val transactions: List<Listed> = emptyList(),
    )

    /** The Dojo only lists the inputs and outputs that belong to the addresses in the question. */
    @Serializable
    private class Listed(
        val hash: String,
        val time: Long,
        @SerialName("block_height") val block: Int? = null,
        val inputs: List<Spent> = emptyList(),
        val out: List<Part> = emptyList(),
    ) {
        fun at(address: String): Movement? {
            val spent = inputs.mapNotNull { it.output }.filter { it.address == address }
            val paid = out.filter { it.address == address }
            return if (spent.isEmpty() && paid.isEmpty()) null else Movement(hash, paid.sumOf { it.sats } - spent.sumOf { it.sats }, time, block, spent.mapNotNull { it.txid }.toSet())
        }
    }

    @Serializable
    private class Spent(@SerialName("prev_out") val output: Part? = null)

    @Serializable
    private class Part(val txid: String? = null, @SerialName("addr") val address: String? = null, @SerialName("value") val sats: Long = 0)

    @Serializable
    private class Entry(
        val address: String? = null,
        @SerialName("final_balance") val sats: Long,
        @SerialName("n_tx") val transactions: Int,
    )

    @Serializable
    private class Unspent(
        @SerialName("addr") val address: String,
        @SerialName("tx_hash") val txid: String,
        @SerialName("tx_output_n") val output: Int,
        @SerialName("value") val sats: Long,
        val confirmations: Int,
    )

    companion object {
        private const val ADDRESSES_AT_ONCE = 25
        private const val LOADING_LOOKS = 3

        /** A stranger's taproot address, paid in testnet4's block 60000. */
        internal const val KNOWN_PAYMENT = "tb1pndxkmm3ukuljjr6yc6e3h9vs37yl76qh2qwmdpz9a0efzdh9usmqy77qet"
        private val TOKEN = Regex("[A-Za-z0-9._=-]{1,4096}")

        /** The address as a Dojo spells it, or null if it isn't one for testnet. */
        fun address(text: String): String? {
            val address = text.trim().let { if (it.startsWith("TB1")) it.lowercase() else it }
            return address.takeIf { Bitcoin.addressToPublicKeyScript(Block.Testnet4GenesisBlock.hash, it).isRight }
        }
    }
}

class SignedTransaction private constructor(internal val hex: String, val txid: String) {
    companion object {
        /** Null unless [text] is one whole transaction with a signature on every coin it spends. */
        fun read(text: String): SignedTransaction? {
            val hex = text.trim().lowercase()
            val transaction = try {
                Transaction.read(hex)
            } catch (_: Exception) {
                return null
            }
            val isSigned = transaction.txIn.all { !it.witness.isNull() || !it.signatureScript.isEmpty() }
            val isWhole = Transaction.write(transaction).joinToString("") { "%02x".format(it) } == hex
            if (transaction.txIn.isEmpty() || transaction.txOut.isEmpty() || !isSigned || !isWhole) return null
            return SignedTransaction(hex, transaction.txid.toString())
        }
    }
}
