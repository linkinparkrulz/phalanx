package app.phalanx.model

import java.security.MessageDigest

/**
 * Stand-ins for addresses, payment codes and hashes.
 *
 * They have realistic lengths so layouts are tested honestly, but no Bitcoin wallet can accept
 * them: the prefixes belong to no network, and the text uses letters that bech32 leaves out.
 */
object DemoText {
    const val ADDRESS_PREFIX = "demo1p"
    const val ADDRESS_LENGTH = 62
    private const val PAYMENT_CODE_LENGTH = 116

    /** Bech32 never contains b, i or o, so an address holding all three can't be valid. */
    private const val INVALID_MARK = "bio"
    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz023456789"

    fun address(seed: String): String =
        ADDRESS_PREFIX + INVALID_MARK +
            text(seed, ADDRESS_LENGTH - ADDRESS_PREFIX.length - INVALID_MARK.length)

    fun paymentCode(seed: String): String =
        "demoPM" + text("payment-code-$seed", PAYMENT_CODE_LENGTH - 6)

    fun hex(seed: String, length: Int = 64): String =
        bytes(seed).take((length + 1) / 2).joinToString("") { "%02x".format(it) }.take(length)

    fun isDemoAddress(text: String): Boolean =
        text.length == ADDRESS_LENGTH && text.startsWith(ADDRESS_PREFIX + INVALID_MARK)

    internal fun bytes(seed: String): Sequence<Byte> = sequence {
        var block = 0
        while (true) {
            val digest = MessageDigest.getInstance("SHA-256")
            yieldAll(digest.digest("phalanx-demo:$seed:${block++}".toByteArray()).asSequence())
        }
    }

    private fun text(seed: String, length: Int): String =
        bytes(seed).take(length)
            .map { ALPHABET[it.toUByte().toInt() % ALPHABET.length] }
            .joinToString("")
}

/**
 * A square that looks like a QR code and can't be scanned. The three corner markers are drawn, but
 * the rest is noise with no valid format information, so a reader finds nothing to decode.
 */
class MockQr(seed: String) {
    private val noise = DemoText.bytes("qr-$seed").take(SIZE * SIZE).map { it.toInt() and 1 == 1 }.toList()

    fun isDark(row: Int, column: Int): Boolean {
        val far = SIZE - MARKER
        return when {
            row < MARKER && column < MARKER -> marker(row, column)
            row < MARKER && column >= far -> marker(row, column - far)
            row >= far && column < MARKER -> marker(row - far, column)
            // The light border around each corner marker.
            row <= MARKER && (column <= MARKER || column >= far - 1) -> false
            row >= far - 1 && column <= MARKER -> false
            else -> noise[row * SIZE + column]
        }
    }

    private fun marker(row: Int, column: Int): Boolean {
        val ring = minOf(row, column, MARKER - 1 - row, MARKER - 1 - column)
        return ring != 1
    }

    companion object {
        const val SIZE = 33
        private const val MARKER = 7
    }
}
