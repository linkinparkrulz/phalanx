package app.phalanx.dojo

import io.matthewnelson.kmp.tor.common.api.GeoipFiles
import io.matthewnelson.kmp.tor.common.api.ResourceLoader
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlin.time.Duration.Companion.seconds

/**
 * The real thing: our Tor, Dojo 1.30.0, Soroban 0.4.2 and Bitcoin Core, on a private Tor network. It runs only after
 * infrastructure/dojo-test/start.sh, with DOJO_TEST set to its folder.
 */
class LocalDojoTest {
    private val pairing = pairing("http://${hostname("dojo")}/test/v2", "testkey1")
    private val dojo = Dojo(pairing, chain, tor::socks)

    @Test
    fun `finds payments, broadcasts, and signs in again`() = runBlocking {
        val status = dojo.connect()
        assertEquals("1.30.0", status.version)
        assertEquals(ctl("bitcoin", "getblockcount").toInt(), status.blockHeight)

        val (paid, unused) = ctl("address") to ctl("address")
        assertTrue(dojo.lookUp(listOf(paid)).single() is AddressReport.NeverUsed)
        val txid = ctl("pay", paid, "0.5")
        val used = eventually { dojo.lookUp(listOf(paid, unused)).first() as? AddressReport.Used }
        assertEquals(50_000_000L, used.sats)
        assertEquals(txid, used.coins.single().txid)
        assertEquals(0, used.coins.single().confirmations)

        ctl("mine", "1")
        // Its sign-ins last 20 seconds, so this also signs in again.
        delay(21.seconds)
        assertEquals(1, eventually { (dojo.lookUp(listOf(paid)).single() as AddressReport.Used).coins.single().takeIf { it.confirmations > 0 } }.confirmations)

        val transaction = SignedTransaction.read(ctl("sign", unused, "0.25"))!!
        // The last byte of the public key, just before the lock time.
        val end = transaction.hex.length - 8
        val broken = transaction.hex.replaceRange(end - 1, end, if (transaction.hex[end - 1] == '0') "1" else "0")
        assertTrue(problemOf { dojo.broadcast(SignedTransaction.read(broken)!!) } is Problem.Refused)
        assertEquals(transaction.txid, dojo.broadcast(transaction))
        assertEquals("sending it twice is harmless", transaction.txid, dojo.broadcast(transaction))
        assertTrue(transaction.txid in ctl("bitcoin", "getrawmempool"))
        assertEquals(25_000_000L, eventually { dojo.lookUp(listOf(unused)).single() as? AddressReport.Used }.sats)
        ctl("mine", "1")
        assertEquals("and so is sending it once it is in a block", transaction.txid, dojo.broadcast(transaction))
    }

    @Test
    fun `a wrong key and a wrong network are told apart`() {
        assertEquals(Problem.BadKey, problemOf { Dojo(pairing(pairing.url.toString(), "wrong"), chain, tor::socks).connect() })
        // This Dojo's Bitcoin isn't testnet4, and none of the networks that the app knows by name.
        val real = Dojo(pairing, Chain.Testnet4, tor::socks)
        assertEquals(Problem.UnknownNetwork, problemOf { real.connect() })
        assertEquals(Problem.UnknownNetwork, problemOf { real.lookUp(listOf(ctl("address"))) })
    }

    @Test
    fun `a stopped index is not reported as an empty address`() = runBlocking {
        val address = ctl("address")
        ctl("index", "off")
        try {
            assertTrue(dojo.lookUp(listOf(address)).single() is AddressReport.Unknown)
        } finally {
            ctl("index", "on")
        }
        assertNotNull(eventually { dojo.lookUp(listOf(address)).single() as? AddressReport.NeverUsed })
    }

    @Test
    fun `a stopped dojo is noticed, and works again later`() = runBlocking {
        dojo.connect()
        ctl("dojo", "off")
        try {
            assertEquals(Problem.Unreachable, problemOf { dojo.connect() })
        } finally {
            ctl("dojo", "on")
        }
        assertNotNull(eventually { runCatching { dojo.connect() }.getOrNull() })
    }

    @Test
    fun `the dojo's soroban works, and reaches the other one`() = runBlocking {
        val soroban = Soroban(dojo.connect().soroban!!, tor::socks)
        soroban.check()
        ctl("announce")
        assertEquals(Reach.Arrives, eventually { soroban.checkReach(20.seconds).takeIf { it == Reach.Arrives } })
    }

    companion object {
        private val folder = System.getenv("DOJO_TEST")?.takeIf { it.isNotEmpty() }?.let(::File)
        private lateinit var tor: Tor
        private lateinit var chain: Chain

        private fun hostname(service: String) = File(folder, "onions/$service/hostname").readText().trim()

        private fun ctl(vararg command: String): String {
            val process = ProcessBuilder(File(folder, "ctl").path, *command).redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader().readText().trim()
            assertEquals(output, 0, process.waitFor())
            return output
        }

        private suspend fun <T : Any> eventually(attempt: suspend () -> T?): T = withTimeout(90.seconds) {
            var result = attempt()
            while (result == null) {
                delay(1.seconds)
                result = attempt()
            }
            result
        }

        @BeforeClass @JvmStatic
        fun connect() {
            assumeTrue("Needs infrastructure/dojo-test", folder != null)
            chain = Chain("the test's own", ctl("bitcoin", "getblockhash", "0"))
            tor = Tor(File.createTempFile("tor", "").apply { delete(); mkdirs() }, PrivateTor::create)
            assertEquals(Problem.TorOff, problemOf { Dojo(pairing("http://${hostname("dojo")}/test/v2"), chain, tor::socks).connect() })
            tor.start()
            val end = runBlocking { withTimeout(60.seconds) { tor.state.first { it is TorState.On || it is TorState.Stuck } } }
            assertTrue("$end", end is TorState.On)
        }

        @AfterClass @JvmStatic
        fun disconnect() {
            if (folder == null) return
            tor.stop()
            assertEquals(TorState.Off, tor.state.value)
            assertNull(tor.socks())
        }
    }
}

/** This computer's Tor program, started by start.sh's script, which keeps it off the real Tor network. */
private class PrivateTor : ResourceLoader.Tor.Exec() {
    companion object {
        fun create(folder: File): ResourceLoader.Tor = getOrCreate(
            folder,
            {
                it.mkdirs()
                GeoipFiles(File(it, "geoip").apply { writeText("") }, File(it, "geoip6").apply { writeText("") })
            },
            { File(System.getenv("DOJO_TEST"), "bin/app-tor") },
            {},
            { "PrivateTor" },
        )
    }
}
