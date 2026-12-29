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
    /** The Dojo doesn't know of payments that this wallet had before, so there may be more coins than it shows. */
    val missesPast: Boolean = false,
) {
    /** The Dojo knows of no payment to this wallet at all, now or before. */
    val isUnused get() = nextReceive == 0u && nextChange == 0u

    val total get() = list.sumOf { it.coin.sats.toLong() }
    val spendable get() = list.filter { it.isSpendable }.sumOf { it.coin.sats.toLong() }
}

/** How far a wallet's addresses were in use when it was last looked at. A backup keeps it, to notice a Dojo that has forgotten something. */
data class Reach(val receive: UInt = 0u, val change: UInt = 0u)

/** The Dojo couldn't answer for every address, so the balance would be wrong. If [isPaid], it knows of a payment that it hasn't loaded. */
class IncompleteAnswer(val isPaid: Boolean) : Exception()

/** One chain of addresses, looked up until [GAP] in a row were never used. All before [ChainScan.next] may have been. */
internal class ChainScan(val coins: List<WalletCoin>, val next: UInt, val missesPast: Boolean)

/** Wallets look this many unused addresses ahead. A coin further away could be missed by one that is restored. */
internal const val GAP = 20u

/** Those before [reached] were in use once, so it always looks past them. */
internal suspend fun scan(chain: Chain, bitcoin: Bitcoin, reached: UInt = 0u, addresses: suspend (UIntRange) -> List<String>): ChainScan {
    val coins = mutableListOf<WalletCoin>()
    var next = 0u
    var start = 0u
    while (start < maxOf(next, reached) + GAP) {
        val range = start until maxOf(next, reached) + GAP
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
    return ChainScan(coins, maxOf(next, reached), missesPast = next < reached)
}
