package app.phalanx.signer

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SealFileTest {
    @get:Rule val folder = TemporaryFolder()

    private val keys = FakeKeys()
    private lateinit var file: File
    private lateinit var seals: SealFile

    @Before fun setUp() {
        file = File(folder.root, "seal")
        seals = SealFile(file, "family", keys)
    }

    private fun seal(generation: Int) = Seal(ByteArray(32) { (it + generation).toByte() }, generation.toULong())

    private fun assertGeneration(generation: Int, actual: Seal?) {
        assertEquals(generation.toULong(), actual!!.generation)
        assertArrayEquals(seal(generation).dbKey, actual.dbKey)
    }

    private fun assertGone(action: () -> Unit) {
        assertThrows(KeeperException.KeyGone::class.java, action)
    }

    @Test fun `nothing is stored at first`() = assertNull(seals.load())

    @Test fun `it returns the last seal, also after a restart`() {
        seals.store(seal(1))
        seals.store(seal(2))
        assertGeneration(2, seals.load())
        assertGeneration(2, SealFile(file, "family", keys).load())
    }

    @Test fun `each seal has its own key, and only the last one is kept`() {
        val used = (1..4).map {
            seals.store(seal(it))
            keys.keys.keys.single()
        }
        assertEquals(4, used.toSet().size)
    }

    @Test fun `an earlier copy of the file can't be opened`() {
        seals.store(seal(1))
        val copy = file.readBytes()
        seals.store(seal(2))
        file.writeBytes(copy)
        assertGone { seals.load() }
    }

    @Test fun `the database key isn't readable in the file`() {
        seals.store(seal(1))
        val text = file.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(seal(1).dbKey.copyOf(8).toString(Charsets.ISO_8859_1) in text)
    }

    @Test fun `any changed byte is refused`() {
        seals.store(seal(1))
        val good = file.readBytes()
        for (i in good.indices) {
            file.writeBytes(good.copyOf().also { it[i] = (it[i] + 1).toByte() })
            assertGone { seals.load() }
        }
        file.writeBytes(good.copyOf(good.size - 1))
        assertGone { seals.load() }
        file.writeBytes(good)
        assertGeneration(1, seals.load())
    }

    @Test fun `another vault's keys are left alone, and its seal isn't accepted`() {
        val other = SealFile(File(folder.root, "other"), "family-2", keys)
        other.store(seal(7))
        seals.store(seal(1))
        seals.store(seal(2))
        assertGeneration(7, other.load())
        File(folder.root, "other").copyTo(file, overwrite = true)
        assertGone { seals.load() }
    }

    @Test fun `a crash before the file is replaced keeps the last seal`() {
        seals.store(seal(1))
        val before = file.readBytes()
        val keysBefore = keys.keys.toMap()
        seals.store(seal(2))
        file.writeBytes(before)
        // The next key was already made, and the last one not yet destroyed.
        keys.keys.putAll(keysBefore)
        assertGeneration(1, seals.load())
        assertEquals(keysBefore.keys, keys.names())
    }

    @Test fun `a crash before the last key is destroyed finishes the job on opening`() {
        seals.store(seal(1))
        val old = file.readBytes()
        val oldKeys = keys.keys.toMap()
        seals.store(seal(2))
        keys.keys.putAll(oldKeys)
        assertGeneration(2, seals.load())
        file.writeBytes(old)
        assertGone { seals.load() }
    }

    @Test fun `it reports a failure if the last key survives`() {
        seals.store(seal(1))
        keys.canDestroy = false
        assertThrows(KeeperException.Unavailable::class.java) { seals.store(seal(2)) }
    }

    @Test fun `an unexpected failure reaches Rust as one it understands`() {
        keys.onCreate = { error("no hardware today") }
        assertThrows(KeeperException.Unavailable::class.java) { seals.store(seal(1)) }
        assertNull(seals.load())
    }
}
