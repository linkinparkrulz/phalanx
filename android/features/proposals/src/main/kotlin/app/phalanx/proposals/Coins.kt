package app.phalanx.proposals

import app.phalanx.dojo.AddressReport
import app.phalanx.signer.Chain
import app.phalanx.signer.Coin

data class WalletCoin(val coin: Coin, val confirmations: Int) {
    /** Someone else can still replace a payment to us before it is in a block. Our own change only comes from the wallet itself. */
    val isSpendable get() = confirmations > 0 || coin.chain == Chain.CHANGE
}

/** What a Dojo knew about the wallet at one moment. A dishonest one can hide coins or make them up, but not spend them. */
data class Coins(
    val list: List<WalletCoin>,
    /** The first address after the last used one. */
    val nextReceive: UInt,
    val nextChange: UInt,
    val receiveAddress: String,
    val feeRate: Long,
) {
    val total get() = list.sumOf { it.coin.sats.toLong() }
    val spendable get() = list.filter { it.isSpendable }.sumOf { it.coin.sats.toLong() }
}

/** The Dojo couldn't answer for every address, so the balance would be wrong. If [isPaid], it knows of a payment that it hasn't loaded. */
class IncompleteAnswer(val isPaid: Boolean) : Exception()

/** One chain of addresses, looked up until [GAP] in a row were never used. */
internal class ChainScan(val coins: List<WalletCoin>, val next: UInt)

/** Wallets look this many unused addresses ahead. A coin further away could be missed by one that is restored. */
internal const val GAP = 20u

internal suspend fun scan(chain: Chain, bitcoin: Bitcoin, addresses: suspend (UIntRange) -> List<String>): ChainScan {
    val coins = mutableListOf<WalletCoin>()
    var next = 0u
    var start = 0u
    while (start < next + GAP) {
        val range = start until next + GAP
        val batch = addresses(range)
        val reports = bitcoin.lookUp(batch).associateBy { it.address }
        range.zip(batch).forEach { (index, address) ->
            when (val report = reports[address]) {
                is AddressReport.NeverUsed -> Unit
                is AddressReport.Used -> {
                    next = index + 1u
                    report.coins.filter { it.output >= 0 && it.sats > 0 }.mapTo(coins) {
                        WalletCoin(Coin(it.txid, it.output.toUInt(), it.sats.toULong(), chain, index), it.confirmations)
                    }
                }
                is AddressReport.Unknown, null -> throw IncompleteAnswer(reports.values.any { it is AddressReport.Unknown && it.isPaid })
            }
        }
        start = range.last + 1u
    }
    return ChainScan(coins, next)
}
