package app.phalanx.dojotest

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoBay
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.Soroban
import app.phalanx.dojo.Tor
import app.phalanx.dojo.TorState
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration.Companion.minutes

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
     * The real Tor network, the real Dojo Bay and people's real Dojos. It only reads, and leaves one test note. It runs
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
        val working = list.testnet.filter { it.isUp }.take(3).count { listing ->
            val dojo = Dojo(listing.pairing, tor)
            try {
                val status = dojo.connect()
                val soroban = status.soroban?.let { Soroban(it, tor) }
                soroban?.check()
                Log.i(TAG, "A Dojo ${status.version} at block ${status.blockHeight}. Soroban reach: ${soroban?.checkReach()}")
                true
            } catch (e: DojoException) {
                Log.i(TAG, "A Dojo didn't work: ${e.problem.text}")
                false
            } finally {
                dojo.close()
            }
        }
        tor.stop()
        assertTrue("None of the listed testnet Dojos worked", working > 0)
    }

    private companion object {
        const val TAG = "DojoLive"
        const val ONION = "dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion"
    }
}
