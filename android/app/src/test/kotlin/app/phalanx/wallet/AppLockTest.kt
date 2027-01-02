package app.phalanx.wallet

import app.phalanx.wallet.AppLock.Answer
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class AppLockTest {
    @get:Rule val folder = TemporaryFolder()

    private var time = 1_000_000L
    private val file by lazy { File(folder.root, "pin") }

    /** The app as it is after a start. */
    private fun start(key: Int = 1) = AppLock(file, { SecretKeySpec(ByteArray(32) { key.toByte() }, "AES") }, { time })

    @Test fun `only the PIN opens it, after every start`() = runBlocking {
        assertTrue(start().isOpen)
        assertTrue(start().set("402713"))
        val lock = start()
        assertFalse(lock.isOpen)
        assertEquals(Answer.Wrong, lock.open("402714"))
        assertFalse(lock.isOpen)
        assertEquals(Answer.Right, lock.open("402713"))
        assertTrue(lock.isOpen)
        assertFalse(start().isOpen)
        assertFalse("402713" in file.readBytes().decodeToString())
    }

    @Test fun `too many wrong tries have to wait, also after the app or the phone was restarted`() = runBlocking {
        start().set("402713")
        repeat(5) { assertEquals(Answer.Wrong, start().open("00000$it")) }
        var lock = start()
        assertEquals("even the right one", Answer.TooSoon, lock.open("402713"))
        assertEquals(30, lock.secondsLeft())
        time += 29_000
        assertEquals(Answer.TooSoon, start().open("402713"))
        time += 1_000
        assertEquals(Answer.Wrong, start().open("000000"))
        lock = start().also { it.look() }
        assertEquals("twice as long", 60, lock.secondsLeft())
        // Android starts to count again when the phone does.
        time = 5_000
        lock = start().also { it.look() }
        assertEquals(55, lock.secondsLeft())
        time = 60_000
        assertEquals(Answer.Right, lock.open("402713"))
        assertEquals("starts again", Answer.Wrong, lock.open("000000"))
        assertEquals(0, lock.secondsLeft())
    }

    @Test fun `it never makes anyone wait longer than an hour`() = runBlocking {
        start().set("402713")
        repeat(40) {
            assertEquals(Answer.Wrong, start().open("000000"))
            time += 3_600_000
        }
        assertEquals(Answer.Right, start().open("402713"))
    }

    @Test fun `it locks after a minute away`() = runBlocking {
        val lock = start()
        lock.left()
        time += 600_000
        lock.returned()
        assertTrue("without a PIN it never does", lock.isOpen)
        lock.set("402713")
        lock.left()
        time += 59_000
        lock.returned()
        assertTrue(lock.isOpen)
        time += 600_000
        lock.returned()
        assertTrue("it was on screen", lock.isOpen)
        lock.left()
        time += 60_000
        lock.returned()
        assertFalse(lock.isOpen)
    }

    @Test fun `it stays shut if the PIN can't be read`() = runBlocking {
        start().set("402713")
        val lock = start(key = 2)
        assertEquals(Answer.Broken, lock.open("402713"))
        assertFalse(lock.isOpen)
    }

    @Test fun `turning it off takes the PIN away`() = runBlocking {
        val lock = start()
        lock.set("402713")
        lock.turnOff()
        assertFalse(lock.isOn)
        assertTrue(start().isOpen)
    }

    @Test fun `PINs that everybody tries first`() {
        for (pin in listOf("000000", "123456", "987654")) assertNotNull(AppLock.weakness(pin))
        for (pin in listOf("402713", "112233", "135791")) assertNull(AppLock.weakness(pin))
    }
}
