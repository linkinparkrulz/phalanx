package app.phalanx.signingtest

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.signer.VaultStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Everything the app offers, on Android with its real Keystore. */
@RunWith(AndroidJUnit4::class)
class PhoneTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = VaultStore(context)
    private val practice = Practice(store)

    @Before fun setUp() = practice.delete()

    @After fun tearDown() = practice.delete()

    @Test fun aWalletSignsSurvivesARestartRefusesOldCopiesAndIsRebuilt() {
        practice.create(2, 3)
        practice.confirmCodes()
        practice.propose(listOf("alice", "carol"))
        val id = practice.view().payment!!.proposal.id
        practice.approve("alice", id)

        assertTrue(practice.load())
        practice.approve("carol", id)
        assertNotNull(practice.view().payment!!.proposal.signedTx)

        val result = practice.tryOldCopy(File(context.noBackupFilesDir, "scratch"))
        assertEquals(OldCopyResult("alice", wasRefused = true, stillWorks = true), result)

        val descriptor = practice.view().descriptor
        assertTrue(practice.replacePhone("carol").isSameWallet)
        practice.recover(listOf("bob", "carol"))
        assertEquals(descriptor, practice.view().descriptor)
    }
}
