package app.phalanx.wallet

import android.net.Uri
import app.phalanx.dojo.Dojo
import app.phalanx.model.AmountFormat
import app.phalanx.model.Denomination
import app.phalanx.model.Sats

/** What a payment's QR code asks for. */
class PaymentRequest(val address: String, val amount: Sats?) {
    companion object {
        private const val SCHEME = "bitcoin:"

        /** An address by itself, or a link as in BIP21. Null if it isn't for testnet, or asks for something that this app can't do. */
        fun read(text: String): PaymentRequest? {
            val code = text.trim()
            if (!code.startsWith(SCHEME, ignoreCase = true)) return Dojo.address(code)?.let { PaymentRequest(it, null) }
            val address = Dojo.address(code.substring(SCHEME.length).substringBefore('?')) ?: return null
            val parts = code.substringAfter('?', "").split('&').associate { part ->
                part.substringBefore('=').lowercase() to Uri.decode(part.substringAfter('=', ""))
            }
            // These change what has to be paid, so the standard says to refuse the ones that an app doesn't know.
            if (parts.keys.any { it.startsWith("req-") }) return null
            val amount = parts["amount"]?.let { AmountFormat.parse(it, Denomination.Btc) ?: return null }
            return PaymentRequest(address, amount?.takeIf { it > Sats.Zero })
        }
    }
}
