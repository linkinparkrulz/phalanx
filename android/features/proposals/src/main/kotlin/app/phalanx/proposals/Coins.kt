package app.phalanx.proposals

import app.phalanx.dojo.AddressReport
import app.phalanx.dojo.Movement
import app.phalanx.signer.Chain
import app.phalanx.signer.Coin

data class WalletCoin(val coin: Coin, val confirmations: Int) {
    /** Someone else can still replace a payment to us before it is in a block. Our own change only comes from the wallet itself. */
    val isSpendable get() = confirmations > 0 || coin.chain == Chain.CHANGE
}

/** One transaction, and what it did to the wallet's balance. A fee that the wallet paid is part of [sats]. */
data class WalletEvent(val txid: String, val sats: Long, val time: Long, val block: Int?)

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
    /** The newest first. */
    val history: List<WalletEvent> = emptyList(),
    /** The Dojo said that there were more transactions than it listed. */
    val missesHistory: Boolean = false,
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
internal class ChainScan(val coins: List<WalletCoin>, val next: UInt, val missesPast: Boolean, val movements: List<Movement>, val missesHistory: Boolean)

/** Puts together what each transaction did to all addresses of the wallet. */
internal fun history(movements: List<Movement>): List<WalletEvent> {
    val all = movements.groupBy { it.txid }
    val events = all.map { (txid, parts) -> WalletEvent(txid, parts.sumOf { it.sats }, parts.minOf { it.time }, parts.firstNotNullOfOrNull { it.block }) }
    return events.groupBy { (it.block != null) to it.time }.toSortedMap(compareBy<Pair<Boolean, Long>> { it.first }.thenByDescending { it.second })
        .values.flatMap { sameTime -> newestFirst(sameTime) { event -> all.getValue(event.txid).flatMap { it.spends } } }
}

/** All in one block have the same time, but one that spends another's coins came after it. */
private fun newestFirst(events: List<WalletEvent>, spends: (WalletEvent) -> List<String>): List<WalletEvent> {
    var rest = events
    return buildList {
        while (rest.isNotEmpty()) {
            val spent = rest.flatMap(spends).toSet()
            // A dishonest Dojo could name two that spend each other.
            val newest = rest.filter { it.txid !in spent }.ifEmpty { rest }.toSet()
            addAll(newest)
            rest = rest.filter { it !in newest }
        }
    }
}

/** Wallets look this many unused addresses ahead. A coin further away could be missed by one that is restored. */
internal const val GAP = 20u

/** Those before [reached] were in use once, so it always looks past them. */
internal suspend fun scan(chain: Chain, bitcoin: Bitcoin, reached: UInt = 0u, addresses: suspend (UIntRange) -> List<String>): ChainScan {
    val coins = mutableListOf<WalletCoin>()
    val movements = mutableListOf<Movement>()
    var missesHistory = false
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
                    movements += report.movements
                    if (report.movements.size < report.transactions) missesHistory = true
                    report.coins.filter { it.output >= 0 && it.sats > 0 }.mapTo(coins) {
                        WalletCoin(Coin(it.txid, it.output.toUInt(), it.sats.toULong(), chain, index), it.confirmations)
                    }
                }
                is AddressReport.Unknown, null -> throw IncompleteAnswer(reports.values.any { it is AddressReport.Unknown && it.isPaid })
            }
        }
        start = range.last + 1u
    }
    return ChainScan(coins, maxOf(next, reached), missesPast = next < reached, movements, missesHistory)
}
