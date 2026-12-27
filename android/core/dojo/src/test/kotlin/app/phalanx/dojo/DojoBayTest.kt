package app.phalanx.dojo

import fr.acinq.bitcoin.Base58
import fr.acinq.bitcoin.Base58Check
import fr.acinq.bitcoin.Crypto
import fr.acinq.bitcoin.DeterministicWallet
import fr.acinq.bitcoin.PrivateKey
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.Base64

private const val OPERATOR_ADDRESS = "1HmVAPcz3hyETMnu4UzgJTw1mmrNcJKVB"

/** The real operator statement and a real listing, from Dojo Bay's source through Sentinel's tests. Both are public. */
private const val REAL_STATEMENT = "-----BEGIN BITCOIN SIGNED MESSAGE-----\n${DojoBay.ADDRESS}\n\nBIP47: ${DojoBay.OPERATOR}\n" +
    "-----BEGIN BITCOIN SIGNATURE-----\nVersion: Bitcoin-qt (1.0)\nAddress: $OPERATOR_ADDRESS\n\n" +
    "IDgHOPHUYpefQnkk2AQqN2ANkTBgTK5d14T5Utdlu4VfR08qYjc8UMOyKNU7fktMCFUvC64OTOlHR3LMblR/cBc=\n-----END BITCOIN SIGNATURE-----"
private const val REAL_LISTING = "-----BEGIN BITCOIN SIGNED MESSAGE-----\n" +
    "{\"pairing\":{\"type\":\"dojo.api\",\"version\":\"1.27.0\",\"apikey\":\"jaf8fQuGD3QBWLjso6BqU4GEFZ8rW77hXGJfpXNq\"," +
    "\"url\":\"http://rwijn27ypfktrhsyrfnob66sjdgpyw6cvlk3ijzyzpj6w36emyk5x5ad.onion/v2\"}," +
    "\"explorer\":{\"type\":\"explorer.btc_rpc_explorer\",\"url\":\"http://mempoolhqx4isw62xs7abwphsq7ldayuidyx2v2oethdhhj6mlo2r6ad.onion\"}}\n\n" +
    "BIP47:\n${DojoBay.OPERATOR}\n" +
    "-----BEGIN BITCOIN SIGNATURE-----\nVersion: Bitcoin-qt (1.0)\n" +
    "Address: $OPERATOR_ADDRESS\n\n" +
    "H6BZzINZjJQz6LVJIduOpAtXrJUt61dNlnmEf5P6DSmUUOO78YmVOc8bg5biESMFUckk1oAJ/CP9/JLqipPb0fM=\n" +
    "-----END BITCOIN SIGNATURE-----"

/** Someone with a payment code, made from a fixed seed. */
private class Owner(seed: Int) {
    private val account = DeterministicWallet.generate(ByteArray(32) { (seed + it).toByte() }).derivePrivateKey("m/47'/1'/0'")
    private val key: PrivateKey = account.derivePrivateKey(0).privateKey
    val code = Base58Check.encode(
        0x47.toByte(),
        byteArrayOf(1, 0) + account.publicKey.value.toByteArray() + account.chaincode.toByteArray() + ByteArray(13),
    )
    val address = Base58Check.encode(Base58.Prefix.PubkeyAddressTestnet, key.publicKey().hash160())

    fun sign(message: String): String {
        val hash = signedMessageHash(message)
        val signature = Crypto.sign(hash, key)
        val id = (0..1).first { Crypto.recoverPublicKey(signature, hash, it) == key.publicKey() }
        val text = Base64.getEncoder().encodeToString(byteArrayOf((31 + id).toByte()) + signature.toByteArray())
        return "-----BEGIN BITCOIN SIGNED MESSAGE-----\n$message\n-----BEGIN BITCOIN SIGNATURE-----\n" +
            "Version: Bitcoin-qt (1.0)\nAddress: $address\n\n$text\n-----END BITCOIN SIGNATURE-----"
    }

    fun listing(page: String = "test/v2") =
        sign("""{"pairing":{"type":"dojo.api","version":"1.30.0","apikey":"abc","url":"http://$ONION/$page"}}""" + "\n\nBIP47:\n$code")
}

class DojoBayTest {
    @get:Rule val onion = FakeOnion()
    private val alice = Owner(1)
    private val mallory = Owner(2)
    private val real = DojoBay(DojoBay.ADDRESS.toHttpUrl(), DojoBay.OPERATOR, onion.tor)

    private fun node(signed: String, status: String = "active") = buildJsonObject {
        put("signed", signed)
        put("status", status)
        put("name", "Al\u202Eice")
        put("paymentCode", mallory.code)
    }

    @Test
    fun `a real payment code gives its real address`() {
        assertEquals(OPERATOR_ADDRESS, notificationAddresses(DojoBay.OPERATOR).first())
        assertTrue(notificationAddresses(DojoBay.OPERATOR.dropLast(1) + "A").isEmpty())
    }

    @Test
    fun `the real statement and listing are accepted`() {
        assertTrue(real.isRunBy(DojoBay.OPERATOR, DojoBay.Operator(REAL_STATEMENT)))
        assertEquals(DojoBay.OPERATOR, DojoBay.check(DojoBay.Node(signed = REAL_LISTING))!!.ownerCode)
        // It is a mainnet Dojo.
        val node = buildJsonObject { put("signed", REAL_LISTING) }
        assertEquals(1, DojoBay.check(DojoBay.Directory(listOf(node))).mainnetCount)
    }

    @Test
    fun `any change to a listing breaks it`() {
        assertNull(DojoBay.check(DojoBay.Node(signed = REAL_LISTING.replace("jaf8", "jaf9"))))
        assertNull(DojoBay.check(DojoBay.Node(signed = REAL_LISTING.replace(DojoBay.OPERATOR, alice.code))))
        assertNull(DojoBay.check(DojoBay.Node(signed = alice.listing().replace(alice.address, mallory.address))))
        assertNull(DojoBay.check(DojoBay.Node(signed = alice.listing("test/v2?x=1"))))
        assertNull(DojoBay.check(DojoBay.Node(signed = "x".repeat(5000))))
        assertNull(DojoBay.check(DojoBay.Node()))
    }

    @Test
    fun `the owner is whoever signed, whatever the directory says`() {
        val listing = DojoBay.check(json.decodeFromString<DojoBay.Node>(node(alice.listing()).toString()))!!
        assertEquals(alice.code, listing.ownerCode)
        assertEquals("Alice", listing.name)
    }

    @Test
    fun `another operator or another address is refused`() {
        val own = DojoBay(DojoBay.ADDRESS.toHttpUrl(), alice.code, onion.tor)
        fun statement(owner: Owner, address: String = DojoBay.ADDRESS, code: String = owner.code) =
            DojoBay.Operator(owner.sign("$address\n\nBIP47: $code"))
        assertTrue(own.isRunBy(alice.code, statement(alice)))
        assertFalse(own.isRunBy(alice.code, statement(mallory)))
        assertFalse(own.isRunBy(alice.code, statement(mallory, code = alice.code)))
        assertFalse(own.isRunBy(alice.code, statement(alice, address = "http://$ONION/other/")))
    }

    @Test
    fun `the list shows signed testnet dojos, running ones first`() {
        onion.respond = {
            if (it.path == "/data/operator.json") {
                MockResponse().setBody(buildJsonObject { put("verifySigned", REAL_STATEMENT) }.toString())
            } else {
                val nodes = listOf(node(alice.listing("test/v2"), "down"), node(alice.listing("test4/v2")), node(alice.listing("v2")), node("?"))
                MockResponse().setBody("""{"nodes":[${nodes.joinToString()},5]}""")
            }
        }
        assertNull(
            problemOf {
                val list = real.list()
                assertEquals(listOf(true, false), list.testnet.map { it.isUp })
                assertEquals(1, list.mainnetCount)
                assertEquals(2, list.refusedCount)
            },
        )
    }

    @Test
    fun `a name that two owners use is pointed out`() {
        fun names(vararg signed: String) = DojoBay.check(DojoBay.Directory(signed.map(::node)))
        val own = names(alice.listing("test/v2"), alice.listing("test4/v2"))
        assertFalse(own.isNameShared(own.testnet.first()))
        val both = names(alice.listing("test/v2"), mallory.listing("v2"))
        assertTrue(both.isNameShared(both.testnet.single()))
    }

    @Test
    fun `an unproven directory is not even asked for its list`() {
        onion.respond = { MockResponse().setBody(buildJsonObject { put("verifySigned", alice.sign(DojoBay.ADDRESS)) }.toString()) }
        assertEquals(Problem.UntrustedDirectory, problemOf { real.list() })
        assertNotNull(onion.requests.single())
    }
}
