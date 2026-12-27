package app.phalanx.dojotest

import app.phalanx.dojo.Pairing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import javax.crypto.spec.SecretKeySpec

class PairingStoreTest {
    @get:Rule val folder = TemporaryFolder()
    private val file by lazy { File(folder.root, "pairing") }

    private fun store(key: Int) = PairingStore(file) { SecretKeySpec(ByteArray(32) { key.toByte() }, "AES") }

    @Test
    fun `a pairing can only be read with its key`() {
        assertNull(store(1).load())
        store(1).save(samplePairing())
        assertFalse(file.readBytes().decodeToString().contains("sample-key"))
        assertEquals(samplePairing().export(), store(1).load()!!.export())
        assertNull(store(2).load())
        file.writeBytes(ByteArray(5))
        assertNull(store(1).load())
        store(1).forget()
        assertFalse(file.exists())
    }
}

internal const val ONION = "dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion"

internal fun samplePairing() =
    (Pairing.read("""{"pairing":{"type":"dojo.api","apikey":"sample-key","url":"http://$ONION/test/v2"}}""") as Pairing.Valid).pairing
