package app.phalanx.model

import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The demo must never show anything that could be paid. */
class DemoSafetyTest {
    private val realAddress = Regex("^(bc1|tb1|bcrt1|[13mn2]).*", RegexOption.IGNORE_CASE)

    @Test
    fun `no sample address or payment code is valid`() {
        val now = 1_800_000_000_000
        val state = SampleData.load(Scenario.Busy, now)
        val wallets = state.wallets + SampleData.load(Scenario.Restored, now).wallets +
            PersonalAccount.entries.map { SampleData.emptyAccount(it, BitcoinNetwork.Testnet, now) }
        assertEquals(ScriptType.entries.toSet(), wallets.map { it.script }.toSet())
        val addresses = wallets.flatMap { wallet ->
            wallet.coins.map { it.address } + wallet.receiveAddress +
                wallet.transactions.flatMap { it.inputs + it.outputs }.map { it.address }
        } + state.proposals.map { it.recipient }
        assertTrue(addresses.isNotEmpty())
        addresses.forEach {
            assertTrue(it, DemoText.isDemoAddress(it))
            assertFalse(it, realAddress.matches(it))
            assertTrue(it, it.length in setOf(62, 42, 35, 34))
        }
        (state.contacts.map { it.paymentCode } + state.identity!!.paymentCode).forEach {
            assertFalse(it, it.startsWith("PM8T"))
            assertEquals(116, it.length)
        }
    }

    @Test
    fun `mock qr codes can't be scanned`() {
        repeat(200) { index ->
            assertFalse("seed $index", decodes(MockQr("seed-$index")))
        }
    }

    private fun decodes(qr: MockQr): Boolean = try {
        val hints = mapOf(DecodeHintType.TRY_HARDER to true)
        QRCodeReader().decode(BinaryBitmap(HybridBinarizer(Source(qr))), hints)
        true
    } catch (_: ReaderException) {
        false
    }

    private class Source(private val qr: MockQr) : LuminanceSource(PIXELS, PIXELS) {
        override fun getRow(y: Int, row: ByteArray?): ByteArray {
            val line = row?.takeIf { it.size >= width } ?: ByteArray(width)
            for (x in 0 until width) {
                val r = y / SCALE - QUIET
                val c = x / SCALE - QUIET
                val dark = r in 0 until MockQr.SIZE && c in 0 until MockQr.SIZE && qr.isDark(r, c)
                line[x] = if (dark) 0 else -1
            }
            return line
        }

        override fun getMatrix(): ByteArray =
            ByteArray(width * height).also { all ->
                for (y in 0 until height) getRow(y, null).copyInto(all, y * width)
            }
    }

    private companion object {
        const val SCALE = 6
        const val QUIET = 4
        const val PIXELS = (MockQr.SIZE + 2 * QUIET) * SCALE
    }
}
