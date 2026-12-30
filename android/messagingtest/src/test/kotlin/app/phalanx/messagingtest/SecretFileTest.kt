package app.phalanx.messagingtest

import app.phalanx.phone.SecretFile
import app.phalanx.phone.Storage
import java.io.File
import java.io.IOException
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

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

    /** Version 0.1.0 kept who was ready in another way. */
    @Test fun `what the first version saved can still be read`() = runBlocking {
        val key = SecretKeySpec(ByteArray(32) { 1 }, "AES")
        SecretFile(File(folder.root, "sessions")) { key }.save(
            """{"sessions":[{"id":"${"ab".repeat(32)}","type":"WALLET_CREATION","state":"COMPLETED","self":"a","terms":{"walletName":"Vault",
            "threshold":2,"participants":["a","b"],"network":"testnet4","createdAt":1,"expiresAt":2},"accepted":["a","b"],"ready":["a","b"]}],
            "outbox":[{"id":"1","session":"${"ab".repeat(32)}","recipient":"b","type":"ACKNOWLEDGEMENT","payload":"{}"}],"seen":{}}""",
        )
        val session = Storage(folder.root) { key }.repository.load().sessions.single()
        assertEquals("Vault", session.terms.walletName)
        assertFalse(session.isReady)
    }
}
