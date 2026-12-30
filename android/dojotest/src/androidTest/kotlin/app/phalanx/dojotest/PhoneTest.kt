package app.phalanx.dojotest

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.designsystem.decodePicture
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoBay
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.PayNym
import app.phalanx.dojo.Soroban
import app.phalanx.dojo.Tor
import app.phalanx.dojo.TorState
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.net.URL
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** What only Android itself can show: its Keystore, and Tor's native code. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theKeystoreProtectsThePairing() {
        val file = File(context.noBackupFilesDir, "test-pairing")
        val text = """{"pairing":{"type":"dojo.api","apikey":"secret","url":"http://$ONION/test/v2"}}"""
        val pairing = (Pairing.read(text) as Pairing.Valid).pairing
        PairingStore(file).save(pairing)
        assertFalse(file.readBytes().decodeToString().contains("secret"))
        assertEquals(pairing.export(), PairingStore(file).load()?.export())
        PairingStore(file).forget()
        assertNull(PairingStore(file).load())
    }

    @Test
    fun torStartsAndStops() = runBlocking {
        val tor = Tor(File(context.noBackupFilesDir, "test-tor"))
        repeat(2) {
            tor.start()
            // Any progress shows that Tor runs. How far it gets depends on the network.
            val state = withTimeout(2.minutes) {
                tor.state.first { it is TorState.On || it is TorState.Stuck || it is TorState.Starting && it.percent > 0 }
            }
            assertFalse("$state", state is TorState.Stuck)
            tor.stop()
            assertEquals(TorState.Off, tor.state.value)
        }
    }

    /**
     * The real Tor network, the real Dojo Bay and people's real Dojos. It only reads, and leaves a few test notes. It runs
     * when asked for: -Pandroid.testInstrumentationRunnerArguments.live=true
     */
    @Test
    fun aRealTestnetDojoAnswers() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live") == "true")
        val tor = Tor(File(context.noBackupFilesDir, "live-tor"))
        tor.start()
        withTimeout(5.minutes) { tor.state.first { it is TorState.On } }
        Log.i(TAG, "Tor is connected")
        val list = DojoBay(tor).list()
        Log.i(TAG, "Dojo Bay: ${list.testnet.size} testnet, ${list.mainnetCount} mainnet, ${list.refusedCount} refused")
        val payNym = PayNym(tor)
        for (code in list.testnet.map { it.ownerCode }.distinct()) {
            val profile = payNym.find(code)
            val found = profile.name?.let { payNym.search(it) }
            Log.i(TAG, "An owner's PayNym: name ${profile.name != null}, picture ${decodePicture(profile.picture)?.width}, found by name ${found?.code == code}, complete ${profile.isComplete}, follows ${payNym.follows(code).size}")
        }
        payNym.close()
        val sorobans = mutableListOf<Soroban>()
        val working = list.testnet.filter { it.isUp }.take(4).count { listing ->
            val dojo = Dojo(listing.pairing, tor)
            try {
                val status = dojo.connect()
                val soroban = status.soroban?.let { Soroban(it, tor) }
                Log.i(TAG, "A Dojo ${status.version} at block ${status.blockHeight}. Shares its Soroban: ${soroban != null}")
                if (soroban != null) {
                    soroban.check()
                    sorobans += soroban
                    Log.i(TAG, "It lists ${soroban.read("soroban.cluster.testnet.nodes").size} Sorobans. Reach: ${soroban.checkReach()}")
                }
                true
            } catch (e: DojoException) {
                Log.i(TAG, "A Dojo didn't work: ${e.problem.text}")
                false
            } finally {
                dojo.close()
            }
        }
        compare(sorobans)
        tor.stop()
        assertTrue("None of the listed testnet Dojos worked", working > 0)
    }

    /**
     * Compares what every listed testnet Dojo says about taproot addresses with a public explorer. Other people's payments
     * of the last hours are used, so it needs no coins. Runs when asked for, like the one above.
     */
    @Test
    fun realTestnetDojosFindTaprootCoins() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live") == "true")
        val tor = Tor(File(context.noBackupFilesDir, "live-taproot-tor"))
        tor.start()
        withTimeout(5.minutes) { tor.state.first { it is TorState.On } }
        val list = DojoBay(tor).list().testnet
        Log.i(TAG, "${list.size} testnet Dojos, ${list.count { it.isUp }} of them up")
        val payments = taprootPayments()
        assertTrue("The explorer had no taproot payments", payments.any { it.isConfirmed })
        var working = 0
        val wrong = list.filter { it.isUp }.filter { listing ->
            val dojo = Dojo(listing.pairing, tor)
            try {
                val status = dojo.connect()
                Log.i(TAG, "${listing.pairing.label}: Dojo ${status.version} at block ${status.blockHeight}, the explorer at ${explorer("blocks/tip/height")}")
                Log.i(TAG, "  Shares its Soroban: ${status.soroban != null}")
                if (!dojo.findsCoins()) {
                    Log.i(TAG, "  It can't find coins")
                    return@filter false
                }
                working++
                var reports = dojo.lookUp(payments.map { it.address }).associateBy { it.address }
                for (again in 1..4) {
                    val unknown = reports.values.filterIsInstance<AddressReport.Unknown>()
                    if (unknown.isEmpty()) break
                    Log.i(TAG, "  ${unknown.size} unknown, ${unknown.count { it.isPaid }} of them known to its index. Asking again")
                    delay(10.seconds)
                    reports = reports + dojo.lookUp(unknown.map { it.address }).associateBy { it.address }
                }
                val missing = payments.filter { payment ->
                    val report = reports[payment.address]
                    val coin = (report as? AddressReport.Used)?.coins?.find { it.txid == payment.txid && it.sats == payment.sats }
                    Log.i(TAG, "  ${if (payment.isConfirmed) "In a block" else "Unconfirmed"}: ${report?.javaClass?.simpleName}, coin found: ${coin != null}, ${coin?.confirmations} confirmations")
                    // An answer that admits it isn't complete is no mistake.
                    (coin == null && report !is AddressReport.Unknown && isStillUnspent(payment)).also { isMissing ->
                        if (isMissing) Log.i(TAG, "  ${difference(payment, report)}")
                    }
                }
                missing.any { it.isConfirmed }
            } catch (e: DojoException) {
                Log.i(TAG, "${listing.pairing.label}: ${e.problem.text}")
                false
            } finally {
                dojo.close()
            }
        }
        tor.stop()
        assertTrue("No listed testnet Dojo can find coins", working > 0)
        assertEquals("Said it finds coins, but missed some", emptyList<String>(), wrong.map { it.pairing.label })
    }

    private class Payment(val address: String, val txid: String, val sats: Long, val isConfirmed: Boolean)

    /** Unspent taproot coins, some from blocks deep enough to stay and some that wait for one. */
    private fun taprootPayments(): List<Payment> {
        val height = explorer("blocks/tip/height").toInt()
        val confirmed = (height - 6 downTo height - 30).asSequence().flatMap { transactions("block/${explorer("block-height/$it")}/txs/0") }
        val waiting = JSONArray(explorer("mempool/recent")).objects().asSequence().mapNotNull {
            // One that was replaced meanwhile is gone.
            try { JSONObject(explorer("tx/${it.getString("txid")}")) } catch (_: FileNotFoundException) { null }
        }
        return confirmed.unspentTaproot().take(5).toList() + waiting.unspentTaproot().take(3).toList()
    }

    /** The test takes minutes, and the coins belong to other people, who can spend them meanwhile. */
    private fun isStillUnspent(payment: Payment) =
        JSONArray(explorer("address/${payment.address}/utxo")).objects().any { it.getString("txid") == payment.txid }

    /** Tells a Dojo that missed a newer payment to an address that it already watched from one that has nothing. */
    private fun difference(payment: Payment, report: AddressReport?): String {
        val known = JSONObject(explorer("address/${payment.address}"))
        val counts = listOf("chain_stats", "mempool_stats").map { known.getJSONObject(it).getInt("tx_count") }
        val used = report as? AddressReport.Used
        return "Missing ${payment.txid} to ${payment.address}. The Dojo knows ${used?.transactions ?: 0} transactions and the coins " +
            "${used?.coins.orEmpty().map { it.txid }}, the explorer ${counts[0]} in blocks and ${counts[1]} waiting"
    }

    private fun transactions(path: String) = JSONArray(explorer(path)).objects()

    private fun Sequence<JSONObject>.unspentTaproot() = mapNotNull { transaction ->
        val txid = transaction.getString("txid")
        val output = transaction.getJSONArray("vout").objects().firstOrNull { it.getString("scriptpubkey_type") == "v1_p2tr" && it.getLong("value") > 0 }
        val address = output?.getString("scriptpubkey_address") ?: return@mapNotNull null
        val known = JSONArray(explorer("address/$address/utxo")).objects().find { it.getString("txid") == txid } ?: return@mapNotNull null
        Payment(address, txid, known.getLong("value"), known.getJSONObject("status").getBoolean("confirmed"))
    }.distinctBy { it.address }

    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    /** Not through Tor, and only about other people's payments. */
    private fun explorer(path: String): String {
        val url = URL("https://mempool.space/testnet4/api/$path")
        // It sometimes answers "not found" for a block that it has.
        for (wait in listOf(300L, 3_000L, 10_000L)) {
            Thread.sleep(wait)
            try {
                return url.readText()
            } catch (e: IOException) {
                Log.i(TAG, "The explorer didn't answer: $e")
            }
        }
        Thread.sleep(30_000)
        return url.readText()
    }

    /**
     * Leaves a note on each Soroban and looks for it on all of them, at the pace of the "normal" mode in Ashigaru's client: a
     * note stays three minutes, is left again every 90 seconds, and is looked for every 15. Ashigaru gives up after two
     * minutes, and this goes on for six.
     */
    private suspend fun compare(sorobans: List<Soroban>) = coroutineScope {
        val boards = sorobans.map { UUID.randomUUID().toString().replace("-", "").repeat(2) }
        val begin = TimeSource.Monotonic.markNow()
        for ((from, soroban) in sorobans.withIndex()) launch {
            var (left, failed) = 0 to 0
            while (begin.elapsedNow() < 5.minutes) {
                runCatching { soroban.post(boards[from], "note") }.onSuccess { left++ }.onFailure { failed++ }
                delay(90.seconds)
            }
            Log.i(TAG, "Soroban ${from + 1} took the note $left times and failed $failed times")
        }
        for ((at, soroban) in sorobans.withIndex()) launch {
            val found = arrayOfNulls<Long>(boards.size)
            val looks = IntArray(boards.size)
            while (begin.elapsedNow() < 6.minutes) {
                for ((from, board) in boards.withIndex()) {
                    val notes = runCatching { soroban.read(board) }.getOrNull() ?: continue
                    looks[from]++
                    if ("note" in notes && found[from] == null) found[from] = begin.elapsedNow().inWholeSeconds
                }
                delay(15.seconds)
            }
            for (from in boards.indices) {
                val result = found[from]?.let { "found after $it seconds" } ?: "never found"
                Log.i(TAG, "Note from Soroban ${from + 1} on Soroban ${at + 1}: $result, in ${looks[from]} looks")
            }
            val listed = runCatching { soroban.read("soroban.cluster.testnet.nodes").size }.getOrNull()
            Log.i(TAG, "Soroban ${at + 1} now lists $listed Sorobans")
        }
    }

    private companion object {
        const val TAG = "DojoLive"
        const val ONION = "dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion"
    }
}
