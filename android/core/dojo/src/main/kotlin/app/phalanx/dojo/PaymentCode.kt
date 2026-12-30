package app.phalanx.dojo

import fr.acinq.bitcoin.Base58
import fr.acinq.bitcoin.Base58Check
import fr.acinq.bitcoin.ByteVector32
import fr.acinq.bitcoin.ByteVector64
import fr.acinq.bitcoin.Crypto
import fr.acinq.bitcoin.DeterministicWallet.ExtendedPublicKey
import fr.acinq.bitcoin.KeyPath
import fr.acinq.bitcoin.byteVector
import java.util.Base64

private val SHAPE = Regex("PM8T[1-9A-HJ-NP-Za-km-z]{112}")

/** The addresses a payment code (BIP47) signs messages with: mainnet's and testnet's. None if it isn't a valid code. */
internal fun notificationAddresses(code: String): List<String> {
    if (!SHAPE.matches(code)) return emptyList()
    return try {
        val (prefix, data) = Base58Check.decode(code)
        if (prefix != 0x47.toByte() || data.size != 80 || data[0] != 1.toByte()) return emptyList()
        val chainCode = ByteVector32(data.copyOfRange(35, 67))
        val key = ExtendedPublicKey(data.copyOfRange(2, 35).byteVector(), chainCode, 3, KeyPath.empty, 0)
        val hash = key.derivePublicKey(0).publicKey.hash160()
        listOf(Base58.Prefix.PubkeyAddress, Base58.Prefix.PubkeyAddressTestnet).map { Base58Check.encode(it, hash) }
    } catch (_: Exception) {
        emptyList()
    }
}

/**
 * The same code without the marks that wallets add to say what they can do, such as Samourai's for segwit payments. They come
 * after the keys, so a code with and without them belongs to the same person. Null if it isn't a valid code.
 */
internal fun plainCode(code: String): String? {
    if (notificationAddresses(code).isEmpty()) return null
    val (prefix, data) = Base58Check.decode(code)
    return Base58Check.encode(prefix, data.copyOf(67) + ByteArray(13))
}

/** Checks a Bitcoin signed message against the kind of address a payment code signs with. */
internal fun isSignedBy(address: String, message: String, signature: String): Boolean = try {
    val bytes = Base64.getDecoder().decode(signature)
    val header = bytes[0].toInt() - 27
    val (prefix, hash) = Base58Check.decode(address)
    val isKeyAddress = prefix == Base58.Prefix.PubkeyAddress || prefix == Base58.Prefix.PubkeyAddressTestnet
    if (bytes.size != 65 || header !in 0..7 || !isKeyAddress) {
        false
    } else {
        val key = Crypto.recoverPublicKey(ByteVector64(bytes.copyOfRange(1, 65)), signedMessageHash(message), header and 3)
        // The header also says which form of the key the address was made from.
        val form = if (header >= 4) key.value.toByteArray() else key.toUncompressedBin()
        Crypto.hash160(form).contentEquals(hash)
    }
} catch (_: Exception) {
    false
}

internal fun signedMessageHash(message: String): ByteArray {
    val magic = "Bitcoin Signed Message:\n".toByteArray()
    val text = message.toByteArray()
    val length = when {
        text.size < 0xfd -> byteArrayOf(text.size.toByte())
        text.size <= 0xffff -> byteArrayOf(0xfd.toByte(), text.size.toByte(), (text.size shr 8).toByte())
        else -> throw IllegalArgumentException("Message too long")
    }
    return Crypto.hash256(byteArrayOf(magic.size.toByte()) + magic + length + text)
}
