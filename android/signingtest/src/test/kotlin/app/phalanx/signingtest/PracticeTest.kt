package app.phalanx.signingtest

import app.phalanx.signer.FakeKeys
import app.phalanx.signer.Stage
import app.phalanx.signer.VaultException
import app.phalanx.signer.VaultStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** Whole wallets, with the real library on this computer. */
class PracticeTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var store: VaultStore
    private lateinit var practice: Practice

    @Before fun setUp() {
        store = VaultStore(File(folder.root, "vaults"), FakeKeys())
        practice = Practice(store)
    }

    @After fun tearDown() = practice.close()

    private fun ready(threshold: Int, count: Int) {
        practice.create(threshold, count)
        val codes = practice.view().members.map { (it.stage as Stage.CompareCode).code }
        assertEquals(1, codes.toSet().size)
        practice.confirmCodes()
        assertTrue(practice.view().members.all { it.stage == Stage.Ready })
    }

    private fun sign(signers: List<String>) {
        practice.propose(signers)
        for (signer in signers) {
            val payment = practice.view().payment!!
            assertNull(payment.proposal.signedTx)
            assertFalse(signer in payment.approved)
            practice.approve(signer, payment.proposal.id)
        }
        assertNotNull(practice.view().payment!!.proposal.signedTx)
    }

    @Test fun `every size signs`() {
        for ((threshold, count) in listOf(2 to 2, 2 to 3, 3 to 5)) {
            ready(threshold, count)
            assertTrue(practice.view().address!!.startsWith("tb1p"))
            sign(Practice.NAMES.take(count).takeLast(threshold))
            practice.delete()
            assertEquals(emptyList<String>(), store.names())
        }
    }

    @Test fun `it continues after a restart with a payment half approved`() {
        ready(2, 3)
        practice.propose(listOf("alice", "carol"))
        val id = practice.view().payment!!.proposal.id
        practice.approve("alice", id)
        val before = practice.view()

        practice = Practice(store.also { practice.close() })
        assertTrue(practice.load())
        assertEquals(before, practice.view())
        practice.approve("carol", id)
        assertNotNull(practice.view().payment!!.proposal.signedTx)
    }

    @Test fun `payments can be cancelled and cleared, and new ones made`() {
        ready(2, 2)
        practice.propose(listOf("bob", "alice"))
        practice.clearPayments()
        assertNull(practice.view().payment)
        sign(listOf("alice", "bob"))
        practice.clearPayments()
        assertNull(practice.view().payment)
        repeat(5) { sign(listOf("bob", "alice")) }
    }

    @Test fun `an old copy is refused and the wallet still works`() {
        ready(2, 3)
        assertEquals(OldCopyResult("alice", wasRefused = true, stillWorks = true), practice.tryOldCopy(File(folder.root, "scratch")))
        assertFalse(File(folder.root, "scratch").exists())
        practice.close()
        assertTrue(practice.load())
    }

    @Test fun `one member comes back on a new phone`() {
        ready(3, 5)
        sign(listOf("alice", "bob", "erin"))
        val names = store.names()
        val before = practice.view().descriptor
        val result = practice.replacePhone("erin")
        assertTrue(result.isSameWallet)
        assertEquals(1, result.codes.size)
        assertEquals(before, practice.view().descriptor)
        assertEquals(names, store.names())
        practice.close()
        assertTrue(practice.load())
        sign(listOf("erin", "carol", "dave"))
        sign(listOf("alice", "bob", "erin"))
    }

    @Test fun `words alone bring the same wallet back`() {
        ready(3, 5)
        val before = practice.view()
        val members = listOf("bob", "carol", "erin")
        practice.recover(members)
        val after = practice.view()
        assertEquals(members, after.members.map { it.name })
        assertEquals(before.descriptor, after.descriptor)
        assertEquals(25, practice.words("erin").words.size)
        sign(members)
    }

    @Test fun `files from another phone don't open`() {
        ready(2, 2)
        practice.close()
        val moved = Practice(VaultStore(File(folder.root, "vaults"), FakeKeys()))
        assertThrows(VaultException.OldCopy::class.java) { moved.load() }
        moved.delete()
        assertFalse(moved.load())
    }
}
