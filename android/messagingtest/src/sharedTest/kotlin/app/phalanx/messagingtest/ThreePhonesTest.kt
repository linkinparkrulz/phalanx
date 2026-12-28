package app.phalanx.messagingtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.SessionId
import app.phalanx.dojo.TorState
import app.phalanx.signer.SealKeys
import app.phalanx.signer.VaultStore
import app.phalanx.soroban.FakeSoroban
import app.phalanx.walletcreation.WalletProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/** Three people with their own identity, storage and vaults, doing what their screens do. Runs on a desktop and on Android. */
@RunWith(AndroidJUnit4::class)
class ThreePhonesTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "${UUID.randomUUID()}")
    private val soroban = FakeSoroban()
    private val scopes = mutableListOf<CoroutineScope>()
    private val keys = mutableMapOf<String, SealKeys>()

    private val network = object : Network {
        override val tor = MutableStateFlow<TorState>(TorState.On(InetSocketAddress(0)))
        override suspend fun connect() = Unit
        override fun http(address: String) = soroban
        override fun offers(): Flow<Offer> = flowOf(Offer("Test", RELAY))
    }

    private fun phone(name: String): Pair<Phone, CoroutineScope> {
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1)).also { scopes += it }
        val own = File(folder, name).apply { mkdirs() }
        val vaults = VaultStore(File(own, "vaults"), keys.getOrPut(name) { testVaultKeys(own.path) })
        return Phone(Storage(own, ::testKey), vaults, network, scope, 100.milliseconds) to scope
    }

    @After fun stop() {
        scopes.forEach { it.cancel() }
        folder.deleteRecursively()
    }

    private suspend fun Phone.until(what: (Screen) -> Boolean) = withTimeoutOrNull(3.minutes) { screen.first(what) }
        ?: throw AssertionError(screen.value.run { "Waited too long: $page, $problem, ${sessions.map { listOf(it.state, it.accepted.size, it.devices.size, it.error, it.reason) }}, ${wallets.values}" })

    private suspend inline fun <reified T : WalletProgress> Phone.untilWallet(id: SessionId, crossinline what: (T) -> Boolean = { true }): T =
        until { screen -> (screen.wallets[id] as? T)?.let(what) == true }.wallets[id] as T

    private suspend fun Phone.start(name: String) = apply {
        until { it.page == Page.Name }
        // Back leads out of the licenses again, also before there is a name.
        open(Page.License(0))
        back()
        until { it.page == Page.Licenses }
        back()
        until { it.page == Page.Name }
        chooseName(name)
        until { it.me != null }
    }

    private fun Phone.card() = screen.value.me!!.write()

    private suspend fun meet(alice: Phone, bob: Phone, charlie: Phone) {
        alice.findRelays()
        alice.useRelay(alice.until { it.offers.isNotEmpty() }.offers.single().address)
        alice.until { it.me?.relay == RELAY }
        for (other in listOf(bob, charlie)) {
            other.addPerson("Here you go: ${alice.card()}")
            // Without choosing one, they use Alice's.
            other.until { it.me?.relay == RELAY && it.people.size == 1 }
            alice.addPerson(other.card())
            other.listen(true)
        }
        alice.until { it.people.size == 2 }
    }

    @Test fun aliceBobAndCharlieMakeAWallet() = runBlocking {
        val alice = phone("alice").first.start("Alice")
        val (bob, bobScope) = phone("bob").let { it.first.start("Bob") to it.second }
        val (charlie, charlieScope) = phone("charlie").let { it.first.start("Charlie") to it.second }
        meet(alice, bob, charlie)
        assertEquals(3, listOf(alice, bob, charlie).map { it.screen.value.me!!.code }.toSet().size)

        alice.createWallet("Family Vault", 2, alice.screen.value.people.map { it.code })
        val invitation = bob.until { it.sessions.isNotEmpty() }.sessions.single()
        assertEquals("Family Vault", invitation.terms.walletName)
        assertEquals(CollaborationState.AWAITING_REVIEW, invitation.state)
        bob.accept(invitation.id)
        alice.until { it.sessions.single().accepted.size == 2 }

        // Bob's app is closed and opened again. His identity and his answer are still there.
        val code = bob.screen.value.me!!.code
        bobScope.coroutineContext.job.cancelAndJoin()
        val bobAgain = phone("bob").first
        val reopened = bobAgain.until { it.sessions.isNotEmpty() }
        assertEquals(code, reopened.me!!.code)
        assertEquals(CollaborationState.AWAITING_PARTICIPANTS, reopened.sessions.single().state)
        assertFalse(reopened.isListening)
        bobAgain.listen(true)

        charlie.accept(charlie.until { it.sessions.isNotEmpty() }.sessions.single().id)
        val everyone = listOf(alice, bobAgain, charlie)
        val codes = everyone.map { it.untilWallet<WalletProgress.CompareCode>(invitation.id) { code -> code.everyoneMatches }.code }
        assertEquals("$codes", 1, codes.toSet().size)
        everyone.forEach { it.confirmCode(invitation.id, codes.first()) }
        val wallets = everyone.map { it.untilWallet<WalletProgress.Made>(invitation.id) }
        assertEquals("$wallets", 1, wallets.toSet().size)
        assertTrue(wallets.first().address.startsWith("tb1p"))
        for (person in everyone) {
            val session = person.screen.value.sessions.single()
            assertEquals(CollaborationState.COMPLETED, session.state)
            assertEquals(3, session.ready.size)
            assertEquals(invitation.fingerprint, session.fingerprint)
        }
        assertFalse(soroban.history.any { "Family" in it.second || wallets.first().address in it.second })

        // It is still there without listening, and goes when its owner deletes it.
        charlieScope.coroutineContext.job.cancelAndJoin()
        val charlieAgain = phone("charlie").first
        assertEquals(wallets.first(), charlieAgain.untilWallet<WalletProgress.Made>(invitation.id))
        charlieAgain.delete(invitation.id)
        charlieAgain.until { it.sessions.isEmpty() && it.page == Page.Home }
        assertTrue(File(folder, "charlie/vaults").list().orEmpty().isEmpty())
        // They may still be saving their last confirmations, and a file that is being replaced can't be read.
        scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
        val files = folder.walk().filter { it.isFile }.toList()
        assertTrue(files.size >= 6)
        assertFalse(files.any { file -> file.readBytes().decodeToString().let { "Family" in it || "Alice" in it || code in it || wallets.first().address in it } })
    }

    @Test fun charlieDeclines() = runBlocking {
        val (alice, bob, charlie) = listOf("Alice", "Bob", "Charlie").map { phone(it).first.start(it) }
        meet(alice, bob, charlie)
        alice.createWallet("Family Vault", 2, alice.screen.value.people.map { it.code })
        charlie.decline(charlie.until { it.sessions.isNotEmpty() }.sessions.single().id)
        for (person in listOf(alice, bob)) {
            val session = person.until { it.sessions.singleOrNull()?.state == CollaborationState.DECLINED }.sessions.single()
            assertEquals(charlie.screen.value.me!!.code, session.endedBy!!.value)
        }
    }

    @Test fun badInputIsRefused() = runBlocking {
        val alice = phone("alice").first.start("Alice")
        val bob = phone("bob").first.start("Bob")
        val card = bob.card()
        for (text in listOf("", "hello", card.dropLast(1), card.replace("PM8T", "PM8S"), card.replace("Bob", "Bob\u202e"), alice.card())) {
            alice.addPerson(text)
            alice.until { it.problem != null }
            assertTrue(text, alice.screen.value.people.isEmpty())
            alice.open(Page.AddPerson)
        }
        alice.useRelay("http://example.com")
        alice.until { it.problem != null }
        alice.useRelay(RELAY)
        alice.until { it.me?.relay == RELAY }
        alice.addPerson(card)
        val id = alice.until { it.people.size == 1 }.people.single().code
        alice.createWallet("Vault", 2, listOf(id))
        alice.until { it.sessions.isNotEmpty() }
        // Bob would look for Alice's messages in the wrong place.
        alice.useRelay(RELAY.replace("/rpc", "/other/rpc"))
        alice.until { it.problem != null }
        assertEquals(RELAY, alice.screen.value.me!!.relay)
    }

    companion object {
        const val RELAY = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/rpc"
    }
}
