package app.phalanx.proposals

import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Dojo
import app.phalanx.dojo.SignedTransaction

/** What a wallet asks the Bitcoin network. A [Dojo] answers it; tests put something else in its place. */
interface Bitcoin {
    suspend fun lookUp(addresses: List<String>): List<AddressReport>

    /** Sats per virtual byte. */
    suspend fun feeRate(): Long

    /** Returns once the payment was taken. Sending the same one twice is harmless. */
    suspend fun broadcast(transaction: SignedTransaction)
}

class DojoBitcoin(private val dojo: Dojo) : Bitcoin {
    override suspend fun lookUp(addresses: List<String>) = dojo.lookUp(addresses)
    override suspend fun feeRate() = dojo.feeRate()
    override suspend fun broadcast(transaction: SignedTransaction) {
        dojo.broadcast(transaction)
    }
}
