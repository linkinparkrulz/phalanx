package app.phalanx.phone

import app.phalanx.dojo.SorobanRelay
import app.phalanx.soroban.PayNymIdentity
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.PlanarYUVLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader

/** Finds a QR code in the camera's picture. */
class CodeReader {
    private val reader = QRCodeReader()

    /** [brightness] holds one byte for each dot, in rows of [rowBytes] of which the first [width] count. Null if there is no code in it. */
    fun read(brightness: ByteArray, rowBytes: Int, width: Int, height: Int): String? {
        // The last row can end early.
        val rows = minOf(height, (brightness.size + rowBytes - width) / rowBytes)
        if (rows < 1) return null
        val picture = PlanarYUVLuminanceSource(brightness, rowBytes, rows, 0, 0, width, rows, false)
        // Programs with a dark look show their codes light on dark.
        return read(picture) ?: read(picture.invert())
    }

    private fun read(picture: LuminanceSource): String? = try {
        reader.decode(BinaryBitmap(HybridBinarizer(picture)), HINTS).text
    } catch (_: ReaderException) {
        null
    }

    private companion object {
        val HINTS = mapOf(DecodeHintType.TRY_HARDER to true)
    }
}

/** What can be added as a person: a card, or a payment code such as Ashigaru shows. */
internal fun scannedPerson(text: String): String? = text.trim().takeIf { PayNymIdentity.isPaymentCode(it) || Card.read(it) != null }

/** The Soroban on someone's card, or an address by itself. */
internal fun scannedRelay(text: String): String? = Card.read(text)?.relay ?: SorobanRelay.address(text)?.let(SorobanRelay::text)
