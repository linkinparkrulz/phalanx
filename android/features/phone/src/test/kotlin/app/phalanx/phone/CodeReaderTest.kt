package app.phalanx.phone

import app.phalanx.soroban.PayNymIdentity
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Random
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

class CodeReaderTest {
    private val relay = "http://dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion/rpc"

    /** A camera's picture of [text]: turned by [degrees], grey, grainy, and with [padding] at the end of each row. */
    private fun picture(text: String, degrees: Double, isInverted: Boolean = false, padding: Int = 64): String? {
        val matrix = Encoder.encode(text, ErrorCorrectionLevel.M).matrix
        val (width, height) = 1280 to 720
        val cell = 480.0 / (matrix.width + 8)
        val (sin, cos) = Math.toRadians(degrees).let { sin(it) to cos(it) }
        val random = Random(1)
        val rowBytes = width + padding
        // Cameras leave out the padding of the last row.
        val bytes = ByteArray(rowBytes * height - padding)
        for (y in 0 until height) for (x in 0 until width) {
            val (dx, dy) = x - width / 2.0 to y - height / 2.0
            val column = floor((dx * cos + dy * sin) / cell + matrix.width / 2.0).toInt()
            val row = floor((dy * cos - dx * sin) / cell + matrix.width / 2.0).toInt()
            val isDark = column in 0 until matrix.width && row in 0 until matrix.width && matrix[column, row] == 1.toByte()
            bytes[y * rowBytes + x] = ((if (isDark != isInverted) 60 else 190) + random.nextInt(21) - 10).toByte()
        }
        return CodeReader().read(bytes, rowBytes, width, height)
    }

    @Test fun `codes as a camera sees them`() {
        // As much as a Dojo's pairing details with a Soroban and a block explorer.
        val pairing = """{"pairing":{"type":"dojo.api","version":"1.27.0","apikey":"${"k".repeat(64)}","url":"${relay.replace("/rpc", "/v2")}"},"explorer":{"type":"explorer.btc_rpc_explorer","url":"$relay"},"soroban":"$relay"}"""
        for (degrees in listOf(0.0, 8.0, 90.0, 200.0)) assertEquals("turned by $degrees", pairing, picture(pairing, degrees))
        assertEquals("light on dark", pairing, picture(pairing, 5.0, isInverted = true))
        assertNull(CodeReader().read(ByteArray(1280 * 720) { 100 }, 1280, 1280, 720))
    }

    @Test fun `who and what a code is for`() {
        val code = PayNymIdentity(ByteArray(32) { 1 }).id.value
        val card = Card("Bob", code, relay)
        assertEquals(card.write(), scannedPerson(card.write()))
        assertEquals(code, scannedPerson(" $code\n"))
        assertEquals(relay, scannedRelay(card.write()))
        assertEquals(relay, scannedRelay(relay))
        for (other in listOf("", "hello", "tb1qw508d6qejxtdg4y5r3zarvary0c5xw7kxpjzsx", card.copy(relay = null).write())) assertNull(other, scannedRelay(other))
        for (other in listOf("", "hello", "+bob", relay)) assertNull(other, scannedPerson(other))
    }
}
