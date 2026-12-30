package app.phalanx.messagingtest

import android.app.ActivityManager
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.collaboration.CollaborationState
import app.phalanx.dojo.Tor
import app.phalanx.phone.ListeningService
import app.phalanx.phone.Page
import app.phalanx.phone.Phone
import app.phalanx.phone.Screen
import app.phalanx.phone.Storage
import app.phalanx.phone.TorNetwork
import app.phalanx.phone.keystoreKey
import app.phalanx.signer.KeystoreKeys
import app.phalanx.signer.SealKeys
import app.phalanx.signer.VaultStore
import app.phalanx.walletcreation.WalletProgress
import java.io.File
import java.util.UUID
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/** On Android the files are protected by its Keystore. */
fun testKey() = keystoreKey()

/** Several people in one app share its Keystore, and their vaults for one wallet have the same name. Android 8 fails on names above about 240 characters. */
fun testVaultKeys(person: String): SealKeys = object : SealKeys {
    private val all = KeystoreKeys()
    private val owner = "${UUID.nameUUIDFromBytes(person.toByteArray())} "
    override fun create(name: String) = all.create(owner + name)
    override fun find(name: String) = all.find(owner + name)
    override fun names() = all.names().filter { it.startsWith(owner) }.map { it.removePrefix(owner) }.toSet()
    override fun destroy(name: String) = all.destroy(owner + name)
}

/**
 * The real Tor network and a real testnet Dojo's Soroban, with new identities each time. It leaves encrypted notes there that
 * expire within minutes. It runs when asked for: -Pandroid.testInstrumentationRunnerArguments.live=true
 */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    @Test fun threePeopleMakeAWalletOverARealSoroban() = runBlocking<Unit> {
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
                val own = File(folder, name).apply { mkdirs() }
                val phone = Phone(Storage(own, ::keystoreKey), VaultStore(File(own, "vaults"), testVaultKeys(own.path)), network, scope)
                phone.until { it.page == Page.Name }
                phone.chooseName(name)
                phone.until { it.me != null }
                phone
            }
            val (alice, bob, charlie) = people
            alice.findServers()
            val all = alice.until { !it.isSearching }.servers
            val server = all.find { it.findsCoins } ?: all.first { it.relay != null }
            // Alice picks it from the list, and the others paste it.
            people.forEach { it.useDojo(server.dojo) }
            for (person in people) {
                val screen = person.until { it.isSetUp || it.problem != null && !it.isConnecting }
                assertTrue("${screen.problem}", screen.isSetUp)
                log("${screen.me!!.name} is set up. Another Dojo's Soroban: ${screen.isRelayBorrowed}")
            }
            for (other in listOf(bob, charlie)) {
                other.addPerson(alice.screen.value.me!!.write())
                other.until { it.people.isNotEmpty() }
                alice.addPerson(other.screen.value.me!!.write())
            }
            alice.createWallet("Live test", 2, alice.until { it.people.size == 2 }.people.map { it.code })
            for (other in listOf(bob, charlie)) {
                val session = other.until { it.sessions.isNotEmpty() }.sessions.single()
                log("${other.screen.value.me!!.name} got the invitation")
                other.accept(session.id)
            }
            val codes = people.map { person ->
                val screen = person.until { (it.wallets.values.singleOrNull() as? WalletProgress.CompareCode)?.everyoneMatches == true }
                (screen.wallets.values.single() as WalletProgress.CompareCode).code
            }
            log("The codes to compare: $codes")
            assertEquals(1, codes.toSet().size)
            for (person in people) person.confirmCode(person.screen.value.sessions.single().id, codes.first())
            val addresses = people.map { person ->
                val screen = person.until { it.wallets.values.singleOrNull() is WalletProgress.Made }
                assertEquals(CollaborationState.COMPLETED, screen.sessions.single().state)
                (screen.wallets.values.single() as WalletProgress.Made).address
            }
            log("The first receive addresses: $addresses")
            assertEquals(1, addresses.toSet().size)

            // The wallet has no coins, so this only shows that the Dojo looks at each address.
            if (!server.findsCoins) {
                log("No Dojo can find coins right now")
                return@runBlocking
            }
            val id = alice.screen.value.sessions.single().id
            alice.lookUp(id)
            val screen = alice.until { it.looking == null }
            val coins = checkNotNull(screen.payments.getValue(id).coins) { "${screen.problem}" }
            log("The Dojo found ${coins.total} sats and suggests ${coins.feeRate} sats per vByte")
            assertEquals(addresses.first(), coins.receiveAddress)
        } finally {
            scope.cancel()
            tor.stop()
            folder.deleteRecursively()
        }
    }

    /** Bob's Soroban is another one than Alice's, and she only knows his payment code. The PayNym directory is only read. */
    @Test fun aPaymentCodeIsEnoughAcrossRealSorobans() = runBlocking<Unit> {
        assumeTrue(InstrumentationRegistry.getArguments().getString("live") == "true")
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "${UUID.randomUUID()}")
        val tor = Tor(File(folder, "tor"))
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
        val begin = TimeSource.Monotonic.markNow()
        fun log(text: String) = Log.i("MessagesLive", "${begin.elapsedNow().inWholeSeconds} s: $text")
        try {
            val (alice, bob) = listOf("Alice", "Bob").map { name ->
                val own = File(folder, name).apply { mkdirs() }
                Phone(Storage(own, ::keystoreKey), VaultStore(File(own, "vaults"), testVaultKeys(own.path)), TorNetwork(tor), scope).also { phone ->
                    phone.until { it.page == Page.Name }
                    phone.chooseName(name)
                    phone.until { it.me != null }
                }
            }
            alice.findServers()
            val servers = alice.until { !it.isSearching }.servers.filter { it.relay != null }.distinctBy { it.relay }
            log("${servers.size} testnet Dojos share a Soroban that answers")
            // Those Dojos can be down. With fewer than two this can't show anything.
            assumeTrue(servers.size >= 2)
            for ((phone, server) in listOf(alice, bob) zip servers) {
                phone.useDojo(server.dojo)
                val screen = phone.until { it.isSetUp || it.problem != null && !it.isConnecting }
                assertEquals("${screen.problem}", server.relay, screen.me?.relay)
            }
            val code = bob.screen.value.me!!.code
            alice.addPerson(code)
            alice.addFound((alice.until { it.page is Page.Found }.page as Page.Found).card)
            alice.until { it.people.isNotEmpty() }
            alice.createWallet("Live test", 2, listOf(code))
            val session = bob.until { it.sessions.isNotEmpty() }.sessions.single()
            log("Bob got the invitation")
            bob.accept(session.id)
            alice.until { it.sessions.single().accepted.size == 2 }
            log("Alice got his answer")
        } finally {
            scope.cancel()
            tor.stop()
            folder.deleteRecursively()
        }
    }

    /** Newer versions of Android refuse such a service unless the manifest says what it is for. */
    @Test fun aServiceKeepsTheAppListening() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        fun isRunning(): Boolean {
            // Deprecated, because it only shows an app its own services.
            @Suppress("DEPRECATION")
            return context.getSystemService(ActivityManager::class.java).getRunningServices(10).any { it.foreground }
        }
        fun await(isOn: Boolean) {
            val end = SystemClock.uptimeMillis() + 30_000
            while (isRunning() != isOn) {
                assertTrue("running: ${!isOn}", SystemClock.uptimeMillis() < end)
                Thread.sleep(100)
            }
        }
        ListeningService.set(context, true)
        await(true)
        ListeningService.set(context, false)
        await(false)
        instrumentation.runOnMainSync(activity::finish)
    }

    private suspend fun Phone.until(what: (Screen) -> Boolean) = withTimeout(8.minutes) { screen.first(what) }
}
