package app.phalanx.messagingtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Coin
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.FoundPayNym
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.PayNymProfile
import app.phalanx.dojo.Problem
import app.phalanx.dojo.SignedTransaction
import app.phalanx.dojo.TorState
import app.phalanx.phone.Card
import app.phalanx.phone.Network
import app.phalanx.phone.Page
import app.phalanx.phone.Phone
import app.phalanx.phone.Screen
import app.phalanx.phone.SecretFile
import app.phalanx.phone.Server
import app.phalanx.phone.Storage
import app.phalanx.proposals.Bitcoin
import app.phalanx.proposals.Draft
import app.phalanx.proposals.PaymentStage
import app.phalanx.signer.SealKeys
import app.phalanx.signer.VaultStore
import app.phalanx.soroban.FakeSoroban
import app.phalanx.soroban.PayNymIdentity
import app.phalanx.walletcreation.WalletProgress
import com.samourai.wallet.bip47.rpc.PaymentCode
import java.io.File
import java.net.InetSocketAddress
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.bitcoinj.core.ECKey
import org.bitcoinj.params.TestNet3Params
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Three people with their own identity, storage and vaults, doing what their screens do. Runs on a desktop and on Android. */
@RunWith(AndroidJUnit4::class)
class ThreePhonesTest {
    private val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.noBackupFilesDir, "${UUID.randomUUID()}")
    /** By address. Notes don't cross between them. */
    private val sorobans = listOf(RELAY, BOBS_RELAY, OTHER_RELAY).associateWith { FakeSoroban() }
    private val scopes = mutableListOf<CoroutineScope>()
    private val keys = mutableMapOf<String, SealKeys>()

    /** A Dojo that knows [coins] by address, and takes every payment. */
    private class FakeChain : Bitcoin {
        val coins = ConcurrentHashMap<String, Long>()
        val broadcasts = CopyOnWriteArrayList<String>()
        @Volatile var isDown = false

        /** It knows of no payment to these, as a Dojo with a gap in its index. */
        val missing = ConcurrentHashMap.newKeySet<String>()

        override suspend fun lookUp(addresses: List<String>) = addresses.map { address ->
            val sats = coins[address].takeUnless { address in missing }
            if (sats == null) AddressReport.NeverUsed(address)
            else AddressReport.Used(address, sats, 1, listOf(Coin("ab".repeat(32), 0, sats, 1)))
        }

        override suspend fun feeRate() = 2L

        override suspend fun broadcast(transaction: SignedTransaction) {
            if (isDown) throw DojoException(Problem.Unreachable)
            broadcasts += transaction.txid
        }
    }

    private val chain = FakeChain()
    @Volatile private var isTorDown = false

    private val network = object : Network {
        override val tor = MutableStateFlow<TorState>(TorState.On(InetSocketAddress(0)))
        override suspend fun connect() {
            if (isTorDown) throw DojoException(Problem.TorOff)
        }
        override fun http(address: String) = sorobans[address]
        override fun bitcoin(dojo: String): Bitcoin = chain
        override fun servers(): Flow<Server> = flowOf(Server("Without a Soroban", export(DOJO), null), Server("Bob's", BOBS_DOJO, BOBS_RELAY), Server("Nothing works", "other", null, findsCoins = false))

        override fun relays() = flow {
            if (isBayDown) throw DojoException(Problem.Unreachable)
            listed.forEach { emit(it) }
        }

        /** One whose owner pasted its details. */
        override suspend fun look(dojo: String) = when (dojo) {
            export(DOJO) -> Server("Without a Soroban", dojo, null)
            export(BOBS_DOJO) -> Server("Bob's", dojo, BOBS_RELAY)
            export(OWN_DOJO) -> Server("Own", dojo, RELAY)
            else -> throw DojoException(Problem.Unreachable)
        }

        override suspend fun payNym(code: String): PayNymProfile {
            questions += code
            if (isDirectoryDown) throw DojoException(Problem.Unreachable)
            return PayNymProfile(claimed[code], byteArrayOf(1))
        }

        override suspend fun search(name: String) = claimed.entries.find { it.value == name }?.let { FoundPayNym(it.value, it.key) }

        override suspend fun claim(code: String, sign: (String) -> String): String {
            // Whoever checks it finds the notification key of this code.
            val key = ECKey.signedMessageToKey("token.1", sign("token.1"))
            assertEquals(PaymentCode(code).notificationAddress(TestNet3Params.get()).addressString, key.toAddress(TestNet3Params.get()).toString())
            return claimed.getOrPut(code) { "+frog${claimed.size}" }
        }

        override suspend fun follows(code: String): List<FoundPayNym> {
            if (isDirectoryDown) throw DojoException(Problem.Unreachable)
            return followed[code].orEmpty().map { FoundPayNym(claimed.getValue(it), it) }
        }

        override suspend fun follow(code: String, target: String, isOn: Boolean, sign: (String) -> String): List<FoundPayNym> {
            if (isDirectoryDown) throw DojoException(Problem.Unreachable)
            followed[code] = followed[code].orEmpty().let { if (isOn) it + target else it - target }
            return follows(code)
        }
    }

    /** The Sorobans on Dojo Bay. */
    @Volatile private var listed = listOf(BOBS_RELAY)
    @Volatile private var isBayDown = false

    /** The PayNym directory's names, by payment code. */
    private val claimed = ConcurrentHashMap<String, String>()
    private val followed = ConcurrentHashMap<String, Set<String>>()
    private val questions = CopyOnWriteArrayList<String>()
    @Volatile private var isDirectoryDown = false

    private fun phone(name: String): Pair<Phone, CoroutineScope> {
        val scope = CoroutineScope(Dispatchers.Default.limitedParallelism(1)).also { scopes += it }
        val own = File(folder, name).apply { mkdirs() }
        val vaults = VaultStore(File(own, "vaults"), keys.getOrPut(name) { testVaultKeys(own.path) })
        return Phone(Storage(own, ::testKey), vaults, network, scope, 100.milliseconds, 100.milliseconds) to scope
    }

    @After fun stop() {
        scopes.forEach { it.cancel() }
        folder.deleteRecursively()
    }

    private suspend fun Phone.until(what: (Screen) -> Boolean) = withTimeoutOrNull(3.minutes) { screen.first(what) }
        ?: throw AssertionError(screen.value.run { "Waited too long: $page, $problem, ${sessions.map { listOf(it.state, it.accepted.size, it.devices.size, it.error, it.reason) }}, ${wallets.values}, $looking, $payments" })

    private suspend inline fun <reified T : WalletProgress> Phone.untilWallet(id: SessionId, crossinline what: (T) -> Boolean = { true }): T =
        until { screen -> (screen.wallets[id] as? T)?.let(what) == true }.wallets[id] as T

    private suspend fun Phone.start(name: String) = apply {
        until { it.page == Page.Name }
        // Back leads out of the licenses again, also before there is a name.
        open(Page.Licenses)
        open(Page.License(0))
        back()
        until { it.page == Page.Licenses }
        back()
        until { it.page == Page.Name }
        chooseName(name)
        // Nothing else comes before the Dojo.
        until { it.me != null && it.page == Page.Dojo && !it.isSetUp }
        back()
        assertEquals(Page.Dojo, screen.value.page)
    }

    private fun Phone.card() = screen.value.me!!.write()

    private suspend fun meet(alice: Phone, bob: Phone, charlie: Phone) {
        // Each connects to a Dojo in one step, and they end up at different Sorobans.
        alice.useDojo(OWN_DOJO)
        assertFalse(alice.until { it.page == Page.Home }.isRelayBorrowed)
        bob.findServers()
        bob.useDojo(bob.until { it.servers.size == 3 }.servers[1].dojo)
        // Charlie's shares none, so any that answers is used.
        charlie.useDojo(DOJO)
        assertTrue(charlie.until { it.page == Page.Home }.isRelayBorrowed)
        bob.until { it.page == Page.Home }
        assertEquals(listOf(RELAY, BOBS_RELAY, BOBS_RELAY), listOf(alice, bob, charlie).map { it.screen.value.me!!.relay })
        for (other in listOf(bob, charlie)) {
            other.addPerson("Here you go: ${alice.card()}")
            other.until { it.people.size == 1 && it.me?.relay == BOBS_RELAY }
            alice.addPerson(other.card())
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
        // Nobody has to switch it on.
        bobAgain.until { it.isListening }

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
        pay(invitation.id, alice, bobAgain, wallets.first().address)
        assertTrue(charlie.screen.value.payments.getValue(invitation.id).payments.isEmpty())
        assertFalse(sorobans.values.flatMap { it.history }.any { "Family" in it.second || wallets.first().address in it.second })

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

    /** [from] proposes, [with] approves, and the Dojo is off when it should be sent. */
    private suspend fun pay(id: SessionId, from: Phone, with: Phone, address: String) {
        // Another Dojo, whose Soroban is another one too. The wallet stays where it is.
        from.useDojo("http://example.com")
        from.until { it.problem != null }
        from.useDojo(BOBS_DOJO)
        from.until { it.me?.relay == BOBS_RELAY && !it.isConnecting }
        assertEquals(RELAY, from.screen.value.sessions.single().terms.relay)
        from.open(Page.Session(id))
        // Opening the page asks the Dojo by itself, and so finds nothing yet.
        from.until { it.payments[id]?.coins != null && it.looking == null }
        chain.coins[address] = 100_000
        from.lookUp(id)
        from.until { it.payments[id]?.coins?.spendable == 100_000L && it.looking == null }
        val signers = listOf(from, with).map { it.screen.value.me!!.code }
        from.prepare(id, Draft(SHOP, 200_000, 2, signers))
        from.until { it.problem != null }
        from.prepare(id, Draft(SHOP, 60_000, 2, signers))
        val review = from.until { it.page is Page.Review }.page as Page.Review
        assertTrue(from.screen.value.payments.getValue(id).payments.isEmpty())
        chain.isDown = true
        from.propose(id, review.offer)
        from.until { it.page is Page.Payment }
        val asked = with.until { screen -> screen.payments[id]?.payments.orEmpty().any { it.stage == PaymentStage.ASKS_ME } }.payments.getValue(id).payments.single()
        assertEquals(60_000L, asked.paid)
        with.approve(id, asked.proposal.id)
        // It tries by itself, and then on request.
        val stuck = from.until { it.problem != null && it.sending.isEmpty() }.payments.getValue(id).payments.single()
        assertEquals(PaymentStage.SIGNED, stuck.stage)
        chain.isDown = false
        from.send(id, asked.proposal.id)
        for (phone in listOf(from, with)) phone.until { it.payments[id]?.payments?.single()?.stage == PaymentStage.SENT }
        assertEquals(listOf(asked.proposal.txid), chain.broadcasts)
    }

    /** Makes a wallet for everyone, the short way. */
    private suspend fun make(alice: Phone, bob: Phone, charlie: Phone): Pair<SessionId, String> {
        meet(alice, bob, charlie)
        alice.createWallet("Family Vault", 2, alice.screen.value.people.map { it.code })
        val id = bob.until { it.sessions.isNotEmpty() }.sessions.single().id
        for (person in listOf(bob, charlie)) person.accept(person.until { it.sessions.isNotEmpty() }.sessions.single().id)
        val everyone = listOf(alice, bob, charlie)
        val codes = everyone.map { it.untilWallet<WalletProgress.CompareCode>(id) { code -> code.everyoneMatches }.code }
        everyone.forEach { it.confirmCode(id, codes.first()) }
        val address = everyone.map { it.untilWallet<WalletProgress.Made>(id).address }.toSet().single()
        // On a slow phone, it can be paid from only a moment after it is shown.
        everyone.forEach { person -> person.until { id in it.payments } }
        return id to address
    }

    private suspend fun Phone.backUp(password: String?): String {
        makeBackup(password)
        val file = until { it.newBackup != null }.newBackup!!
        // It doesn't count before it is saved.
        assertFalse(screen.value.unsaved.isEmpty())
        backupSaved(true)
        until { it.newBackup == null && it.unsaved.isEmpty() && it.savedAt != null }
        return file
    }

    /** A new phone, with nothing of the old one but the file. */
    private suspend fun comeBack(name: String, file: String): Phone {
        val phone = phone(name).first
        phone.until { it.page == Page.Name }
        phone.open(Page.Restore)
        phone.chooseBackup("something else")
        phone.until { it.problem != null }
        phone.chooseBackup(file)
        phone.until { it.chosenBackup != null }
        phone.restore("wrong")
        phone.until { it.problem != null && !it.isWorking }
        assertTrue(File(folder, "$name/vaults").list().orEmpty().isEmpty())
        phone.restore(PASSWORD)
        phone.until { it.page == Page.Home && it.sessions.isNotEmpty() }
        return phone
    }

    private suspend fun Phone.accept(id: SessionId, other: Phone) {
        val person = other.screen.value.me!!.code
        val code = until { it.payments[id]?.newPhones?.containsKey(person) == true }.payments.getValue(id).newPhones.getValue(person)
        assertEquals(other.until { it.payments[id]?.myPhoneCode != null }.payments.getValue(id).myPhoneCode, code)
        acceptPhone(id, person, code)
        until { it.payments[id]?.newPhones?.isEmpty() == true }
    }

    private suspend fun payTogether(id: SessionId, from: Phone, with: Phone) {
        from.open(Page.Session(id))
        from.lookUp(id)
        from.until { it.payments[id]?.coins?.spendable == 100_000L && it.looking == null }
        from.prepare(id, Draft(SHOP, 60_000, 2, listOf(from, with).map { it.screen.value.me!!.code }))
        from.propose(id, (from.until { it.page is Page.Review }.page as Page.Review).offer)
        val asked = with.until { screen -> screen.payments[id]?.payments.orEmpty().any { it.stage == PaymentStage.ASKS_ME } }.payments.getValue(id).payments.single { it.stage == PaymentStage.ASKS_ME }
        with.approve(id, asked.proposal.id)
        with.until { screen -> screen.payments[id]?.payments.orEmpty().any { it.proposal.id == asked.proposal.id && it.stage == PaymentStage.SENT } }
        assertTrue(asked.proposal.txid in chain.broadcasts)
    }

    @Test fun lostPhonesComeBack() = runBlocking {
        val (alice, bob, charlie) = listOf("Alice", "Bob", "Charlie").map { phone(it).first.start(it) }
        val (id, address) = make(alice, bob, charlie)
        chain.coins[address] = 100_000
        bob.open(Page.Session(id))
        bob.lookUp(id)
        bob.until { it.payments[id]?.coins?.total == 100_000L && it.looking == null }
        alice.until { it.unsaved.isNotEmpty() }
        // The same backup without the password again, which Bob makes after he has seen the coin.
        bob.backUp(PASSWORD)
        bob.makeBackup()
        val bobs = bob.until { it.newBackup != null }.newBackup!!
        val (alices, charlies) = listOf(alice, charlie).map { it.backUp(PASSWORD) }
        // With its quotes, as it is written inside. Three letters alone turn up in encrypted text by chance, about once in 50 files.
        for (secret in listOf("\"Bob\"", "Family", address, bob.screen.value.me!!.code)) assertFalse(secret, secret in bobs)

        // Bob loses his phone, and nobody else does.
        scopes[1].coroutineContext.job.cancelAndJoin()
        val bobAgain = comeBack("bob on a new phone", bobs)
        assertEquals(bob.screen.value.me, bobAgain.screen.value.me)
        assertEquals(bob.screen.value.people, bobAgain.screen.value.people)
        assertEquals(address, bobAgain.untilWallet<WalletProgress.Made>(id).address)
        assertTrue(bobAgain.until { it.payments.isNotEmpty() }.payments.getValue(id).isLinking)
        // He sees the coins before anyone has accepted him, and that a Dojo misses some.
        chain.missing += address
        bobAgain.open(Page.Session(id))
        bobAgain.lookUp(id)
        val doubtful = bobAgain.until { it.payments[id]?.coins != null && it.looking == null }.payments.getValue(id).coins!!
        assertTrue(doubtful.missesPast && doubtful.total == 0L && doubtful.receiveAddress != address)
        chain.missing.clear()
        bobAgain.lookUp(id)
        assertFalse(bobAgain.until { it.payments[id]?.coins?.total == 100_000L && it.looking == null }.payments.getValue(id).coins!!.missesPast)
        alice.accept(id, bobAgain)
        // Her backup still knows the old one.
        alice.until { it.unsaved.isNotEmpty() }
        bobAgain.until { it.payments[id]?.isLinking == false }
        payTogether(id, bobAgain, alice)
        charlie.accept(id, bobAgain)
        bobAgain.until { it.sessions.single().awaiting.isEmpty() && it.payments[id].let { wallet -> wallet != null && wallet.myPhoneCode == null } }

        // Then everyone does, and only two come back. Their backups are from before Bob's new phone.
        scopes.forEach { it.coroutineContext.job.cancelAndJoin() }
        val aliceAgain = comeBack("alice on a new phone", alices)
        val charlieAgain = comeBack("charlie on a new phone", charlies)
        aliceAgain.accept(id, charlieAgain)
        charlieAgain.accept(id, aliceAgain)
        for (phone in listOf(aliceAgain, charlieAgain)) phone.until { it.payments[id]?.isLinking == false }
        payTogether(id, charlieAgain, aliceAgain)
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

    @Test fun peopleFindEachOtherByPayNym() = runBlocking {
        val (alice, scope) = phone("alice").let { it.first.start("Alice") to it.second }
        val bob = phone("bob").first.start("Bob")
        for (person in listOf(alice, bob)) {
            person.useDojo(BOBS_DOJO)
            person.until { it.isSetUp && !it.isConnecting }
        }
        val (mine, theirs) = listOf(alice, bob).map { it.screen.value.me!!.code }
        assertTrue("nobody claims without asking", claimed.isEmpty())
        bob.open(Page.PayNym)
        bob.claimPayNym()
        assertEquals("+frog0", bob.until { it.payNyms[theirs]?.name != null && !it.isAsking }.payNyms.getValue(theirs).name)

        alice.open(Page.AddPerson)
        alice.addPerson("+nobody")
        alice.until { it.problem != null && !it.isAsking }
        alice.addPerson("+frog0")
        val found = (alice.until { it.page is Page.Found }.page as Page.Found).card
        assertEquals(Card("+frog0", theirs), found)
        assertTrue("only after a look", alice.screen.value.people.isEmpty())
        alice.back()
        assertEquals(Page.AddPerson, alice.screen.value.page)
        alice.addPerson(theirs)
        alice.addFound((alice.until { it.page is Page.Found }.page as Page.Found).card)
        alice.until { it.people == listOf(found) }

        // They use the same Soroban, so the invitation arrives without a card. Bob sees who it is from.
        alice.claimPayNym()
        alice.until { it.payNyms[mine]?.name != null && !it.isAsking }
        alice.createWallet("Holiday", 2, listOf(theirs))
        bob.until { it.sessions.isNotEmpty() && it.payNyms[mine]?.name == "+frog1" }

        // Bob's card adds where he looks for invitations, and the directory doesn't replace it.
        alice.addPerson(bob.card())
        alice.until { it.people == listOf(bob.screen.value.me) }
        alice.addFound(found)
        alice.addPerson("")
        alice.until { it.problem != null }
        assertEquals(listOf(bob.screen.value.me), alice.screen.value.people)

        // What is known is kept, and not asked again.
        scope.coroutineContext.job.cancelAndJoin()
        questions.clear()
        isDirectoryDown = true
        val again = phone("alice").first
        val screen = again.until { it.people.isNotEmpty() && it.payNyms.size == 2 && it.sessions.isNotEmpty() }
        assertEquals(setOf("+frog0", "+frog1"), screen.payNyms.values.map { it.name }.toSet())
        assertTrue(screen.payNyms.values.all { it.picture.contentEquals(byteArrayOf(1)) })
        assertFalse(questions.any { it == mine || it == theirs })

        // Somebody new comes up again until the directory answers.
        val charlie = PayNymIdentity(ByteArray(32) { 3 }).id.value
        again.addPerson(Card("Charlie", charlie, RELAY).write())
        // Nothing on screen changes meanwhile.
        withTimeout(1.minutes) { while (questions.count { it == charlie } < 2) delay(50.milliseconds) }
        isDirectoryDown = false
        assertEquals(null, again.until { it.payNyms[charlie]?.picture != null }.payNyms.getValue(charlie).name)
    }

    @Test fun followedPeopleCanBeInvited() = runBlocking {
        val (alice, scope) = phone("alice").let { it.first.start("Alice") to it.second }
        val bob = phone("bob").first.start("Bob")
        for (person in listOf(alice, bob)) {
            person.useDojo(BOBS_DOJO)
            person.until { it.isSetUp && !it.isConnecting }
            person.claimPayNym()
            person.until { screen -> screen.payNyms[screen.me?.code]?.name != null && !screen.isAsking }
        }
        val (mine, theirs) = listOf(alice, bob).map { it.screen.value.me!!.code }
        val card = Card("+frog1", theirs)
        alice.follow(theirs, true)
        assertEquals(listOf(card), alice.until { it.follows.isNotEmpty() && !it.isAsking }.contacts)
        assertTrue("only in the directory", alice.screen.value.people.isEmpty())
        alice.until { it.payNyms[theirs]?.picture != null }
        alice.createWallet("Holiday", 2, listOf(theirs))
        bob.until { it.sessions.isNotEmpty() }

        // It is still there without the directory. Once that answers again, its list counts.
        scope.coroutineContext.job.cancelAndJoin()
        isDirectoryDown = true
        val again = phone("alice").first
        assertEquals(listOf(card), again.until { it.me != null && it.sessions.isNotEmpty() }.contacts)
        again.follow(theirs, false)
        again.until { it.problem != null && !it.isAsking }
        assertEquals(listOf(card), again.screen.value.follows)
        followed.clear()
        isDirectoryDown = false
        again.until { it.follows.isEmpty() }
        again.follow(theirs, true)
        again.until { it.follows == listOf(card) && !it.isAsking }
        again.addPerson(bob.card())
        assertEquals(listOf(bob.screen.value.me), again.until { it.people.isNotEmpty() }.contacts)
        again.follow(theirs, false)
        assertEquals(1, again.until { it.follows.isEmpty() && !it.isAsking }.contacts.size)
        again.follow(mine, true)
        again.until { it.problem != null }
        assertTrue(followed.values.all { it.isEmpty() })
    }

    /** Neither has the other's card, and their Sorobans share nothing. */
    @Test fun aPayNymIsEnoughAcrossSorobans() = runBlocking {
        val (alice, bob, charlie) = listOf("Alice", "Bob", "Charlie").map { phone(it).first.start(it) }
        isBayDown = true
        listed = listOf(BOBS_RELAY, OTHER_RELAY)
        // Alice's Soroban isn't on Dojo Bay, Bob's is, and Charlie has the same one as Alice.
        alice.useDojo(OWN_DOJO)
        bob.useDojo(BOBS_DOJO)
        charlie.useDojo(OWN_DOJO)
        for (person in listOf(alice, bob, charlie)) {
            person.until { it.isSetUp && !it.isConnecting }
            person.claimPayNym()
            person.until { screen -> screen.payNyms[screen.me?.code]?.name != null && !screen.isAsking }
        }
        suspend fun Phone.add(other: Phone) = other.screen.value.me!!.code.also { code ->
            addPerson(other.screen.value.payNyms.getValue(code).name!!)
            addFound((until { it.page is Page.Found }.page as Page.Found).card)
            until { screen -> screen.people.any { it.code == code } }
        }
        val codes = listOf(bob, charlie).map { alice.add(it) }
        alice.createWallet("Vault", 2, codes)
        // Dojo Bay is down, so only Charlie can be reached.
        val id = charlie.until { it.sessions.isNotEmpty() }.sessions.single().id
        assertEquals(codes.take(1), alice.until { it.sought.size == 1 }.sought.map { it.second.value })
        assertTrue(bob.screen.value.sessions.isEmpty())
        isBayDown = false
        for (person in listOf(bob, charlie)) person.accept(person.until { it.sessions.isNotEmpty() }.sessions.single().id)
        val everyone = listOf(alice, bob, charlie)
        assertEquals(1, everyone.map { it.untilWallet<WalletProgress.CompareCode>(id) { code -> code.everyoneMatches }.code }.toSet().size)
        assertTrue(alice.screen.value.sought.isEmpty())
        assertEquals(RELAY, bob.screen.value.sessions.single().terms.relay)

        // The other way, the invitation can't come to Alice's own. She looks at one from Dojo Bay for that reason, and Bob doesn't have to.
        assertTrue(alice.until { it.meeting != null }.meeting in listed)
        assertEquals(null, bob.screen.value.meeting)
        bob.createWallet("Holiday", 2, listOf(bob.add(alice)))
        val second = alice.until { it.sessions.size == 2 }.sessions.first { it.terms.walletName == "Holiday" }
        assertEquals(BOBS_RELAY, second.terms.relay)
        alice.accept(second.id)
        bob.until { screen -> screen.sessions.single { it.id == second.id }.accepted.size == 2 }

        // Once her own Soroban is on Dojo Bay, she needs no other.
        alice.useDojo(BOBS_DOJO)
        assertEquals(listOf(BOBS_RELAY, RELAY), alice.until { it.me?.relay == BOBS_RELAY && it.meeting == null }.inboxes)
    }

    @Test fun itListensByItselfUnlessItIsSwitchedOff() = runBlocking {
        val (alice, scope) = phone("alice").let { it.first.start("Alice") to it.second }
        assertFalse(alice.screen.value.isListening)
        alice.useDojo(BOBS_DOJO)
        alice.until { it.connections[BOBS_RELAY] == TransportState.CONNECTED }
        scope.coroutineContext.job.cancelAndJoin()

        // Without Tor it says so, and goes on by itself once Tor is back.
        isTorDown = true
        val (again, second) = phone("alice")
        again.until { it.isListening && it.listeningProblem != null }
        isTorDown = false
        again.until { it.listeningProblem == null && it.connections[BOBS_RELAY] == TransportState.CONNECTED }
        again.listen(false)
        again.until { !it.isListening }
        second.coroutineContext.job.cancelAndJoin()

        val last = phone("alice").first
        last.until { it.page == Page.Home }
        // Later taps wait for whatever opening the app still does.
        last.addPerson("")
        last.until { it.problem != null }
        assertFalse("it was switched off", last.screen.value.isListening)
        last.listen(true)
        last.until { it.connections[BOBS_RELAY] == TransportState.CONNECTED }
        Unit
    }

    @Test fun badInputIsRefused() = runBlocking {
        val alice = phone("alice").first.start("Alice")
        val bob = phone("bob").first.start("Bob")
        val card = bob.card()
        for (text in listOf("", "hello", card.dropLast(1), card.replace("PM8T", "PM8S"), card.replace("Bob", "Bob\u202e"), card.replace("Bob", "+bob"), alice.card())) {
            alice.addPerson(text)
            alice.until { it.problem != null }
            assertTrue(text, alice.screen.value.people.isEmpty())
            alice.open(Page.AddPerson)
        }
        for (dojo in listOf("hello", DOJO.replace("dojobay", "dojobaz"))) {
            alice.useDojo(dojo)
            alice.until { it.problem != null && !it.isConnecting }
            assertFalse(alice.screen.value.isSetUp)
        }
        alice.useRelay("http://example.com")
        alice.until { it.problem != null }
        assertFalse(alice.screen.value.isSetUp)
    }

    /** Bob still has Alice's card from before she changed her Dojo. */
    @Test fun anOldCardStillWorks() = runBlocking {
        val (alice, bob, charlie) = listOf("Alice", "Bob", "Charlie").map { phone(it).first.start(it) }
        meet(alice, bob, charlie)
        alice.useDojo(BOBS_DOJO)
        alice.until { it.me?.relay == BOBS_RELAY && !it.isConnecting }
        bob.createWallet("Holiday", 2, listOf(alice.screen.value.me!!.code))
        val session = alice.until { it.sessions.isNotEmpty() }.sessions.single()
        assertEquals(BOBS_RELAY, session.terms.relay)
        alice.accept(session.id)
        bob.until { it.sessions.single().accepted.size == 2 }
        Unit
    }

    /** Files as version 0.3 left them: a Soroban and a Dojo chosen separately, and wallets that don't say where their messages are. */
    @Test fun aWalletFromBeforeStaysOnItsSoroban() = runBlocking {
        val own = File(folder, "alice").apply { mkdirs() }
        val identity = PayNymIdentity(ByteArray(32) { 1 })
        val other = PayNymIdentity(ByteArray(32) { 2 }).id
        val terms = """{"walletName":"Vault","threshold":2,"participants":["${identity.id.value}","${other.value}"],"network":"testnet4","createdAt":1,"expiresAt":2}"""
        val session = """{"id":"${"ab".repeat(32)}","type":"WALLET_CREATION","state":"COMPLETED","self":"${identity.id.value}","terms":$terms,"wallets":{"${identity.id.value}":"x","${other.value}":"x"}}"""
        SecretFile(File(own, "profile"), ::testKey).save("""{"entropy":"${"01".repeat(32)}","name":"Alice","relay":"$RELAY"}""")
        SecretFile(File(own, "sessions"), ::testKey).save("""{"sessions":[$session]}""")
        val alice = phone("alice").first
        // No first step for someone who is set up already.
        assertEquals(Page.Home, alice.until { it.sessions.singleOrNull()?.terms?.relay == RELAY }.page)
        alice.useDojo(BOBS_DOJO)
        alice.until { it.me?.relay == BOBS_RELAY && !it.isConnecting }
        val wallet = alice.screen.value.sessions.single()
        assertEquals(RELAY, wallet.terms.relay)
        // If that Soroban is gone, its owners can move the wallet.
        alice.open(Page.Session(wallet.id))
        alice.open(Page.Relay(wallet.id))
        alice.useRelay(BOBS_RELAY)
        assertEquals(Page.Session(wallet.id), alice.until { it.sessions.single().terms.relay == BOBS_RELAY && it.page is Page.Session }.page)
    }

    companion object {
        const val RELAY = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/rpc"
        const val DOJO = """{"pairing":{"type":"dojo.api","version":"1.30.0","apikey":"key1","url":"http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/test/v2"}}"""
        private const val BOBS_RELAY = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/bob/rpc"
        private const val OTHER_RELAY = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/other/rpc"
        private val BOBS_DOJO = export(DOJO.replace("key1", "key2"))
        private val OWN_DOJO = DOJO.replace("key1", "key3")
        private fun export(dojo: String) = (Pairing.read(dojo) as Pairing.Valid).pairing.export()
        private const val PASSWORD = "crumb-otter-lens-plaza-siren-vocal"
        private const val SHOP = "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx"
    }
}
