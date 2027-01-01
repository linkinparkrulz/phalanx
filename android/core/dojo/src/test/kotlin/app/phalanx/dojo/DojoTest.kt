package app.phalanx.dojo

import fr.acinq.bitcoin.OutPoint
import fr.acinq.bitcoin.Satoshi
import fr.acinq.bitcoin.ScriptWitness
import fr.acinq.bitcoin.Transaction
import fr.acinq.bitcoin.TxId
import fr.acinq.bitcoin.TxIn
import fr.acinq.bitcoin.TxOut
import fr.acinq.bitcoin.byteVector
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import kotlin.time.Duration.Companion.milliseconds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val ADDRESS = "tb1psr54urp0a4zjg2temls9h9jca3prxnwaqtjdlsevfa9vc48fuvnsr0p45n"
private const val OTHER = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"

/** Dojo 1.30.0's answers, copied from a real one. */
class DojoTest {
    @get:Rule val onion = FakeOnion()
    private val dojo = Dojo(pairing(), Chain.Testnet4, onion.tor, loading = 1.milliseconds)

    private var genesis = Chain.Testnet4.genesis
    private var rightKey = "key1"
    private var signIns = 0
    private val answers = mutableMapOf(
        "latest-block" to """{"height":120000,"hash":"00","time":1798403625}""",
        "support/services" to """{"services":[{"type":"explorer","url":"https://mempool.space/testnet4"},""" +
            """{"type":"soroban","kind":"rpc","url":"http://$ONION/rpc","keyAnnounce":"nodes"}]}""",
    )

    init {
        onion.respond = ::respond
    }

    private fun error(code: Int, error: String) = MockResponse().setResponseCode(code).setBody("""{"status":"error","error":$error}""")

    private fun respond(request: RecordedRequest): MockResponse {
        val path = request.requestUrl!!.encodedPath.removePrefix("/test/v2/")
        if (path == "auth/login") {
            if (request.body.clone().readUtf8() != "apikey=$rightKey") return error(401, "\"Invalid API key\"")
            return MockResponse().setBody("""{"authorizations":{"access_token":"token${++signIns}","refresh_token":"r"}}""")
        }
        if (request.getHeader("Authorization") != "Bearer token$signIns") return error(401, "\"Invalid JSON Web Token\"")
        if (path == "header/$genesis") return MockResponse().setBody("""{"height":0,"hash":"$genesis"}""")
        val body = answers[path] ?: return error(400, "\"Error\"")
        return MockResponse().setHeader("X-Dojo-Version", "1.30.0").setBody(body)
    }

    private fun paths() = onion.requests.map { it.requestUrl!!.encodedPath.removePrefix("/test/v2/") }

    @Test
    fun `connecting tells what the dojo is`() = runBlocking {
        val status = dojo.connect()
        assertEquals("1.30.0", status.version)
        assertEquals(120_000, status.blockHeight)
        assertEquals(SorobanAddress.of("http://$ONION/rpc", null), status.soroban)
        assertTrue("the key never goes into a page address", onion.requests.none { "key1" in it.path!! || "token" in it.path!! })
    }

    @Test
    fun `a dojo whose index is off, wrong or silent doesn't find coins`() = runBlocking {
        val known = Dojo.KNOWN_PAYMENT
        answers["seen"] = """{"$known":true}"""
        assertTrue(dojo.findsCoins())
        assertEquals(listOf(known), onion.requests.last().requestUrl!!.queryParameterValues("addresses"))
        for (answer in listOf("""{"$known":false}""", "{}")) {
            answers["seen"] = answer
            assertFalse(answer, dojo.findsCoins())
        }
        answers.remove("seen")
        assertFalse("without an importer it gives an error", dojo.findsCoins())
        rightKey = "key2"
        signIns = 9
        assertEquals("that says nothing about the index", Problem.BadKey, problemOf { dojo.findsCoins() })
    }

    @Test
    fun `the fee rate is rounded up, and never below one`() = runBlocking {
        answers["fees"] = """{"2":9,"4":5,"6":2.1,"12":1,"24":1}"""
        assertEquals(3L, dojo.feeRate())
        answers["fees"] = """{"2":0,"4":0,"6":0,"12":0,"24":0}"""
        assertEquals(1L, dojo.feeRate())
    }

    @Test
    fun `soroban is optional, and only an onion address counts`() = runBlocking {
        answers["support/services"] = """{"services":[]}"""
        assertNull(dojo.connect().soroban)
        answers["support/services"] = """{"services":[{"type":"soroban","kind":"rpc","url":"http://example.com/rpc"}]}"""
        assertNull(dojo.connect().soroban)
    }

    @Test
    fun `a wrong key is named, and nothing else is asked`() {
        rightKey = "key2"
        assertEquals(Problem.BadKey, problemOf { dojo.connect() })
        assertEquals(listOf("auth/login"), paths())
    }

    @Test
    fun `another network is named, and gets no addresses or transactions`() {
        genesis = Chain.Others[0].genesis
        assertEquals(Problem.WrongNetwork("mainnet"), problemOf { dojo.connect() })
        assertEquals(Problem.WrongNetwork("mainnet"), problemOf { dojo.lookUp(listOf(ADDRESS)) })
        assertEquals(Problem.WrongNetwork("mainnet"), problemOf { dojo.broadcast(transaction()) })
        assertTrue(paths().all { it == "auth/login" || it.startsWith("header/") })
        assertTrue(onion.requests.none { ADDRESS in it.path!! })
    }

    @Test
    fun `an unproven network is not used`() {
        genesis = "00"
        assertEquals(Problem.UnknownNetwork, problemOf { dojo.lookUp(listOf(ADDRESS)) })
        assertTrue("wallet" !in paths())
    }

    @Test
    fun `an expired sign-in is renewed once`() = runBlocking {
        dojo.connect()
        signIns++
        answers["wallet"] = wallet(ADDRESS to 1)
        assertEquals(1, dojo.lookUp(listOf(ADDRESS)).size)
        assertEquals(2, paths().count { it == "auth/login" })
    }

    private fun wallet(vararg found: Pair<String, Int>) =
        """{"wallet":{"final_balance":0},"addresses":[${found.joinToString { (a, n) -> """{"address":"$a","final_balance":${n * 700},"n_tx":$n}""" }}],""" +
            """"txs":[],"unspent_outputs":[{"tx_hash":"aa","tx_output_n":1,"value":700,"addr":"$ADDRESS","confirmations":0}]}"""

    @Test
    fun `a zero counts only if the dojo's index confirms it`() = runBlocking {
        answers["wallet"] = wallet(ADDRESS to 1, OTHER to 0)
        answers["seen"] = """{"$OTHER":false}"""
        val (used, unused) = dojo.lookUp(listOf(ADDRESS, OTHER, ADDRESS))
        assertEquals(700L, (used as AddressReport.Used).sats)
        assertEquals(0, used.coins.single().confirmations)
        assertTrue(unused is AddressReport.NeverUsed)

        // What Dojo answers while its index is down.
        answers["seen"] = "{}"
        assertTrue(dojo.lookUp(listOf(OTHER)).single() is AddressReport.Unknown)
        // The index knows payments that the Dojo hasn't loaded.
        answers["seen"] = """{"$OTHER":true}"""
        assertTrue(dojo.lookUp(listOf(OTHER)).single() is AddressReport.Unknown)
        // It uses Bitcoin Core as its index, which can't tell.
        answers -= "seen"
        assertTrue(dojo.lookUp(listOf(OTHER)).single() is AddressReport.Unknown)
        // It left the address out.
        answers["wallet"] = wallet(ADDRESS to 1)
        assertTrue(dojo.lookUp(listOf(OTHER)).single() is AddressReport.Unknown)
    }

    @Test
    fun `a payment that the dojo is still loading is waited for`() = runBlocking {
        answers["wallet"] = wallet(ADDRESS to 0)
        answers["seen"] = """{"$ADDRESS":true}"""
        var looks = 0
        onion.respond = {
            if (it.path!!.contains("wallet") && ++looks == 3) answers["wallet"] = wallet(ADDRESS to 1)
            this@DojoTest.respond(it)
        }
        assertEquals(700L, (dojo.lookUp(listOf(ADDRESS)).single() as AddressReport.Used).sats)
        assertEquals(3, looks)
    }

    @Test
    fun `each address gets what every transaction did to it`() = runBlocking {
        val change = """{"n":1,"value":300,"addr":"$ADDRESS"}"""
        val spent = """{"vin":0,"prev_out":{"txid":"aa","vout":1,"value":1000,"addr":"$ADDRESS"},"sequence":1}"""
        answers["wallet"] = """{"addresses":[{"address":"$ADDRESS","final_balance":300,"n_tx":2},{"address":"$OTHER","final_balance":500,"n_tx":1}],"unspent_outputs":[],"txs":[""" +
            """{"hash":"bb","time":20,"result":-200,"inputs":[$spent],"out":[$change,{"n":0,"value":500,"addr":"$OTHER"}]},""" +
            """{"block_height":7,"hash":"aa","time":10,"result":1000,"inputs":[],"out":[{"n":1,"value":1000,"addr":"$ADDRESS"}]}]}"""
        val (first, second) = dojo.lookUp(listOf(ADDRESS, OTHER)).map { report ->
            (report as AddressReport.Used).movements.map { listOf(it.txid, it.sats, it.time, it.block, it.spends) }
        }
        assertEquals(listOf(listOf("bb", -700L, 20L, null, setOf("aa")), listOf("aa", 1000L, 10L, 7, emptySet<String>())), first)
        assertEquals(listOf(listOf<Any?>("bb", 500L, 20L, null, emptySet<String>())), second)
    }

    @Test
    fun `addresses of other networks are refused`() {
        for (it in listOf("bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", ADDRESS.dropLast(1), "hello", "")) assertNull(it, Dojo.address(it))
        assertEquals(ADDRESS, Dojo.address(" ${ADDRESS.uppercase()} "))
    }

    private fun transaction(): SignedTransaction {
        val spent = TxIn(OutPoint(TxId("11".repeat(32)), 0), 0xfffffffdL).updateWitness(ScriptWitness(listOf(ByteArray(64).byteVector())))
        val transaction = Transaction(2, listOf(spent), listOf(TxOut(Satoshi(1000), ByteArray(22).byteVector())), 0)
        return SignedTransaction.read(Transaction.write(transaction).joinToString("") { "%02x".format(it) })!!
    }

    @Test
    fun `broadcasting reports what happened`() {
        val transaction = transaction()
        answers["pushtx/"] = """{"status":"ok","data":"${transaction.txid}"}"""
        assertNull(problemOf { assertEquals(transaction.txid, dojo.broadcast(transaction)) })
        assertEquals("tx=${transaction.hex}", onion.requests.last().body.readUtf8())

        answers["pushtx/"] = """{"status":"ok","data":"${"22".repeat(32)}"}"""
        assertEquals(Problem.BadAnswer, problemOf { dojo.broadcast(transaction) })

        fun refuse(error: String) = onion.apply {
            respond = { if ("pushtx" in it.path!!) error(400, error) else this@DojoTest.respond(it) }
        }
        refuse("""{"code":-26,"message":"min relay fee not met"}""")
        assertEquals(Problem.Refused("min relay fee not met"), problemOf { dojo.broadcast(transaction) })
        refuse("""{"code":-27,"message":"Transaction outputs already in utxo set"}""")
        assertNull(problemOf { dojo.broadcast(transaction) })
        onion.respond = {
            if ("pushtx" in it.path!!) MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST) else respond(it)
        }
        assertEquals(Problem.MaybeSent, problemOf { dojo.broadcast(transaction) })
    }

    @Test
    fun `text that is not one signed transaction is refused`() {
        val hex = transaction().hex
        for (it in listOf("", "zz", hex.dropLast(2), hex + "00", hex.replace("0140" + "00".repeat(64), "00"))) {
            assertNull(SignedTransaction.read(it))
        }
    }
}
