package app.phalanx.messagingtest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import javax.crypto.spec.SecretKeySpec

class SecretFileTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, key: Int = 1) = SecretFile(File(folder.root, name)) { SecretKeySpec(ByteArray(32) { key.toByte() }, "AES") }

    @Test fun `only its own key and name open it`() {
        assertNull(file("a").load())
        file("a").save("a secret")
        file("a").save("another secret")
        assertEquals("another secret", file("a").load())
        val saved = File(folder.root, "a")
        assertFalse("secret" in saved.readBytes().decodeToString())
        assertThrows(IOException::class.java) { file("a", key = 2).load() }
        saved.copyTo(File(folder.root, "b"))
        assertThrows(IOException::class.java) { file("b").load() }
        saved.writeBytes(ByteArray(5))
        assertThrows(IOException::class.java) { file("a").load() }
    }
}
