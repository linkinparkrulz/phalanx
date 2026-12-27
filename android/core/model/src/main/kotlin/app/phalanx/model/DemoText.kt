package app.phalanx.model

import java.security.MessageDigest

/**
 * Stand-ins for addresses, payment codes and hashes.
 *
 * They have realistic lengths so layouts are tested honestly, but no Bitcoin wallet can accept
 * them: the prefixes belong to no network, and the text uses letters that bech32 leaves out.
 */
object DemoText {
    private const val PAYMENT_CODE_LENGTH = 116

    private const val ALPHABET = "abcdefghijklmnopqrstuvwxyz023456789"

    fun address(seed: String, script: ScriptType = ScriptType.Taproot): String =
        script.addressPrefix + text(seed, script.addressLength - script.addressPrefix.length)

    fun paymentCode(seed: String): String =
        "demoPM" + text("payment-code-$seed", PAYMENT_CODE_LENGTH - 6)

    fun hex(seed: String, length: Int = 64): String =
        bytes(seed).take((length + 1) / 2).joinToString("") { "%02x".format(it) }.take(length)

    fun isDemoAddress(text: String): Boolean =
        ScriptType.entries.any { text.length == it.addressLength && text.startsWith(it.addressPrefix) }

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

/**
 * The features of a stand-in for a pepehash, the picture that a PayNym directory makes from a
 * payment code. The same code always gives the same picture. The real ones come from the directory,
 * which the demo never contacts, so these are drawn on the phone and look different.
 */
class MockPepehash(paymentCode: String) {
    private val picks = DemoText.bytes("pepehash-$paymentCode").take(6).map { it.toUByte().toInt() }.toList()

    val background = picks[0] % BACKGROUNDS
    val skin = picks[1] % SKINS
    val armour = picks[2] % ARMOURS
    val headwear = Headwear.entries[picks[3] % Headwear.entries.size]
    val eyes = Eyes.entries[picks[4] % Eyes.entries.size]
    val mouth = Mouth.entries[picks[5] % Mouth.entries.size]

    enum class Headwear { Jingasa, Kabuto, Headband, Topknot }
    enum class Eyes { Open, Sleepy, Aside, Patch }
    enum class Mouth { Smile, Flat, Smirk, Open }

    companion object {
        const val BACKGROUNDS = 8
        const val SKINS = 6
        const val ARMOURS = 5
    }
}
