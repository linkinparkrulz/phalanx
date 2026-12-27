package app.phalanx.messagingtest

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.collaboration.CollaborationState
import app.phalanx.dojo.Tor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/** On Android the files are protected by its Keystore. */
fun testKey() = keystoreKey()

/**
 * The real Tor network and a real testnet Dojo's Soroban, with new identities each time. It leaves encrypted notes there that
 * expire within minutes. It runs when asked for: -Pandroid.testInstrumentationRunnerArguments.live=true
 */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    @Test fun threePeopleAgreeOverARealSoroban() = runBlocking {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live") == "true")
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "${UUID.randomUUID()}")
        val tor = Tor(File(folder, "tor"))
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
        val begin = TimeSource.Monotonic.markNow()
        fun log(text: String) = Log.i("MessagesLive", "${begin.elapsedNow().inWholeSeconds} s: $text")
        try {
            // They share one Tor here, because one app can't run three. Everything else is separate.
            val network = TorNetwork(tor)
            val people = listOf("Alice", "Bob", "Charlie").map { name ->
                val phone = Phone(Storage(File(folder, name).apply { mkdirs() }, ::keystoreKey), network, scope)
                phone.until { it.page == Page.Name }
                phone.chooseName(name)
                phone.until { it.me != null }
                phone
            }
            val (alice, bob, charlie) = people
            alice.findRelays()
            val offer = alice.until { it.offers.isNotEmpty() || !it.isSearching }.offers.first()
            log("Using a testnet Dojo's Soroban")
            alice.useRelay(offer.address)
            alice.until { it.me?.relay != null }
            for (other in listOf(bob, charlie)) {
                other.addPerson(alice.screen.value.me!!.write())
                other.until { it.me?.relay != null }
                alice.addPerson(other.screen.value.me!!.write())
                other.listen(true)
            }
            alice.createWallet("Live test", 2, alice.until { it.people.size == 2 }.people.map { it.code })
            for (other in listOf(bob, charlie)) {
                val session = other.until { it.sessions.isNotEmpty() }.sessions.single()
                log("${other.screen.value.me!!.name} got the invitation")
                other.accept(session.id)
            }
            for (person in people) {
                person.until { it.sessions.single().state == CollaborationState.COMPLETED }
                log("${person.screen.value.me!!.name} sees all three ready")
            }
        } finally {
            scope.cancel()
            tor.stop()
            folder.deleteRecursively()
        }
    }

    private suspend fun Phone.until(what: (Screen) -> Boolean) = withTimeout(8.minutes) { screen.first(what) }
}
