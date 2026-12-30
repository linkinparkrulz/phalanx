package app.phalanx.soroban

import app.phalanx.collaboration.ParticipantId
import com.samourai.wallet.bip47.rpc.BIP47Account
import com.samourai.wallet.bip47.rpc.BIP47Wallet
import com.samourai.wallet.bip47.rpc.Bip47Encrypter
import com.samourai.wallet.bip47.rpc.Bip47EncrypterImpl
import com.samourai.wallet.bip47.rpc.PaymentCode
import com.samourai.wallet.bip47.rpc.java.Bip47UtilJava
import com.samourai.wallet.crypto.CryptoUtil
import com.samourai.wallet.hd.HD_WalletFactoryGeneric
import com.samourai.wallet.util.FormatsUtilGeneric
import org.bitcoinj.params.TestNet3Params
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.security.Security

/**
 * A person's BIP47 keys, made by Ashigaru's own code. Testnet only. [toString] shows nothing, because [entropy] is a
 * secret.
 */
class PayNymIdentity(entropy: ByteArray) {
    internal val encrypter: Bip47Encrypter

    /** The payment code. */
    val id: ParticipantId

    init {
        require(entropy.size == 16 || entropy.size == 32)
        val wallet = HD_WalletFactoryGeneric.getInstance().getBIP44(entropy, "", NETWORK)
        val account: BIP47Account = BIP47Wallet(wallet).getAccount(0)
        encrypter = Bip47EncrypterImpl(account, crypto, Bip47UtilJava.getInstance())
        id = ParticipantId(account.paymentCode.toString())
    }

    /**
     * Signs a login token of the PayNym directory with the notification key. That key also signs logins elsewhere and Dojo Bay
     * listings, so the caller has to make sure that [token] is nothing else.
     */
    fun signToken(token: String): String = encrypter.sign(token)

    companion object {
        /** Ashigaru uses these for every testnet. They only affect address formats and the path to the keys. */
        internal val NETWORK = TestNet3Params.get()

        private val crypto: CryptoUtil by lazy {
            // Android ships a cut-down provider under the same name, without Bitcoin's curve. Ashigaru's code asks by name.
            val full = BouncyCastleProvider()
            if (Security.getProvider(full.name)?.javaClass != full.javaClass) {
                Security.removeProvider(full.name)
                Security.addProvider(full)
            }
            CryptoUtil.getInstance(full)
        }

        private val SHAPE = Regex("PM8T[1-9A-HJ-NP-Za-km-z]{112}")

        /** Checks its form, checksum and key. */
        fun isPaymentCode(text: String) = SHAPE.matches(text) && try {
            FormatsUtilGeneric.getInstance().isValidPaymentCode(text) && PaymentCode(text).notificationAddress(NETWORK) != null
        } catch (_: Exception) {
            false
        }
    }
}
