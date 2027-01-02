package app.phalanx.backup

import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.CollaborationSessionType
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.WalletTerms
import app.phalanx.proposals.Reach
import app.phalanx.signer.FakeKeys
import app.phalanx.signer.Member
import app.phalanx.signer.Network
import app.phalanx.signer.OpenVaults
import app.phalanx.signer.Stage
import app.phalanx.signer.VaultStore
import app.phalanx.signer.newPlan
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupTest {
    @get:Rule val folder = TemporaryFolder()

    private fun problemOf(action: () -> Unit) = assertThrows(BackupProblem::class.java) { action() }.message

    @Test fun `it opens however the keyboard writes an accent`() {
        val file = BackupFile.write(BackupFile.lock("crumb-\u00e9-otter"), "contents")
        for (password in listOf("crumb-\u00e9-otter", "crumb-e\u0301-otter")) assertEquals("contents", BackupFile.open(file, password).contents)
        assertEquals("The password is wrong, or the file is damaged.", problemOf { BackupFile.open(file, "crumb-e-otter") })
    }

    /** Made by the prototype, with the age authors' JavaScript library. */
    @Test fun `it opens a file that other software made`() {
        val file = javaClass.getResource("/other-software.txt")!!.readText()
        assertEquals("""{"hello":"from other software"}""", BackupFile.open(file, "crumb-\u00e9-otter").contents)
    }

    /** Alice's share of a throwaway wallet, written by version 0.9.0, when the app was called Phalanx. */
    @Test fun `it restores a wallet from before the new name`() = runBlocking {
        val file = javaClass.getResource("/phalanx-0.9.0.txt")!!.readText()
        val wallet = Json.decodeFromString(WalletBackup.serializer(), BackupFile.open(file, "crumb-otter").contents)
        val open = OpenVaults(VaultStore(folder.newFolder("new"), FakeKeys()))
        assertTrue(WalletBackups(open).restore(listOf(wallet), ALICE, "testnet4", 5).sessions.single().canPay)
        open.closeAll()
    }

    @Test fun `other files are explained`() {
        val file = BackupFile.write(BackupFile.lock("password"), "contents")
        BackupFile.check("\uFEFF$file")
        assertEquals("This backup is from a newer version of Yumitori. Update the app first.", problemOf { BackupFile.check(file.replace("\"version\": 1", "\"version\": 2")) })
        for (other in listOf("hello", "[]", "{}", """{"format":[]}""", """{"payload":"x","version":2}""")) assertEquals(other, "This isn't a Yumitori backup.", problemOf { BackupFile.check(other) })
        for (other in listOf("", file.take(file.length / 2))) assertEquals(other, "This isn't a complete Yumitori backup.", problemOf { BackupFile.check(other) })
        assertEquals("Choose a password.", problemOf { BackupFile.lock("") })
    }

    /** Alice and Bob make a 2 of 2 wallet by hand. */
    private fun wallet(): Pair<OpenVaults, WalletTerms> {
        val people = listOf("alice", "bob")
        val stores = people.map { VaultStore(folder.newFolder(it), FakeKeys()) }
        val vaults = stores.map { it.create(ID.value) }
        val plan = newPlan(Network.TESTNET4, "Vault", 2u, people.zip(vaults).map { (name, vault) -> Member(name, vault.status().device) }, false)
        vaults.forEach { it.join(plan) }
        fun talk() = repeat(20) {
            for ((from, to) in listOf(0 to 1, 1 to 0)) vaults[from].letterFor(people[to])?.let { vaults[to].receive(people[from], it.bytes) }
        }
        talk()
        vaults.forEach { it.confirmCode() }
        talk()
        vaults.forEach { assertEquals(Stage.Ready, it.status().stage) }
        vaults.forEach { it.close() }
        return OpenVaults(stores[0]) to WalletTerms("Vault", 2, people.map(::ParticipantId), "testnet4", 1, 2)
    }

    @Test fun `all of it comes back, or nothing`() = runBlocking {
        val (vaults, terms) = wallet()
        val session = CollaborationSession(
            ID, CollaborationSessionType.WALLET_CREATION, CollaborationState.COMPLETED, ALICE, terms,
        )
        val good = WalletBackups(vaults).make(session, Reach(7u, 3u))
        assertEquals(Reach(7u, 3u), good.reach)
        val new = VaultStore(folder.newFolder("new"), FakeKeys())
        val open = OpenVaults(new)
        fun restore(vararg wallets: WalletBackup, self: ParticipantId = ALICE, network: String = "testnet4") =
            runBlocking { WalletBackups(open).restore(wallets.toList(), self, network, 5) }
        fun WalletBackup.with(terms: WalletTerms = this.terms, number: Int = shareNumber, words: String = this.words, receive: String = this.receive, session: SessionId = this.session, record: String = this.record) =
            WalletBackup(session, terms, number, words, record, receive, change)
        val swapped = good.words.split(" ").let { listOf(it[1], it[0]) + it.drop(2) }.joinToString(" ")
        val bad = listOf(
            good.with(terms = terms.copy(threshold = 3)), good.with(terms = terms.copy(participants = terms.participants.reversed())), good.with(number = 2),
            good.with(words = swapped), good.with(words = ""), good.with(receive = good.change), good.with(session = SessionId("../alice")), good.with(record = "?"), good.with(record = ""),
        )
        for ((i, wallet) in bad.withIndex()) {
            val second = wallet.with(session = if (wallet.session == ID) SessionId("cd".repeat(32)) else wallet.session)
            problemOf { restore(good, second) }
            assertTrue("$i left something behind", new.names().isEmpty())
        }
        problemOf { restore(good, self = ParticipantId("mallory")) }
        problemOf { restore(good, network = "mainnet") }
        problemOf { restore(good, good) }
        assertTrue(new.names().isEmpty())

        // One that an earlier attempt left behind doesn't matter.
        new.create(ID.value).close()
        val back = restore(good).sessions.single()
        assertTrue(back.canPay)
        assertEquals(setOf(ParticipantId("bob")), back.awaiting)
        assertEquals(open.exclusive { open.open(ID.value).status().device }, back.devices[ALICE])
        assertEquals(listOf(ID.value), new.names())
        open.closeAll()
    }

    private companion object {
        val ID = SessionId("ab".repeat(32))
        val ALICE = ParticipantId("alice")
    }
}
