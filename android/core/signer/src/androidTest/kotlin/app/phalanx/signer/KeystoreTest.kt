package app.phalanx.signer

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What the tests on a computer can't show: Android's own Keystore and file system. */
@RunWith(AndroidJUnit4::class)
class KeystoreTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val folder = File(context.noBackupFilesDir, "keystore-test")
    private val keys = KeystoreKeys()
    private lateinit var seals: SealFile

    @Before fun setUp() {
        folder.deleteRecursively()
        folder.mkdirs()
        seals = SealFile(File(folder, "seal"), "keystore-test", keys)
        seals.destroy()
    }

    @After fun tearDown() {
        seals.destroy()
        folder.deleteRecursively()
    }

    private fun mine() = keys.names().filter { "keystore-test" in it }

    @Test fun onlyTheLastSealOpens() {
        val file = File(folder, "seal")
        seals.store(Seal(ByteArray(32) { 1 }, 1u))
        val old = file.readBytes()
        val oldKey = mine().single()
        seals.store(Seal(ByteArray(32) { 2 }, 2u))

        assertEquals(1, mine().size)
        assertEquals(null, keys.find(oldKey))
        val seal = SealFile(file, "keystore-test", KeystoreKeys()).load()!!
        assertArrayEquals(ByteArray(32) { 2 }, seal.dbKey)
        assertEquals(2uL, seal.generation)

        file.writeBytes(old)
        assertThrows(KeeperException.KeyGone::class.java) { seals.load() }
    }

    @Test fun keysNeverLeaveTheKeystore() {
        seals.store(Seal(ByteArray(32), 1u))
        assertEquals(null, keys.find(mine().single())!!.encoded)
        keys.protection()
        assertEquals(emptyList<String>(), keys.names().filter { "probe" in it })
    }

    @Test fun aVaultLivesOutsideBackups() {
        val store = VaultStore(context)
        if ("test" in store.names()) store.delete("test")
        val device = store.create("test").use { it.status().device }
        assertEquals(device, store.open("test").use { it.status().device })
        assertEquals(context.noBackupFilesDir, store.place("test").parentFile!!.parentFile)
        store.delete("test")
        assertThrows(VaultException.NotFound::class.java) { store.open("test") }
    }
}
