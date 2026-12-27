package app.phalanx.model

/** The exact contents of a proposed spend. Reviewers see these numbers and nothing derived later. */
data class SpendPlan(
    val inputs: List<Coin>,
    val amount: Sats,
    val change: Sats,
    val fee: Sats,
    val feeRate: Long,
    val vsize: Long,
) {
    init {
        require(inputs.map { it.amount }.total() == amount + change + fee)
    }

    /** What the wallet gives up: the payment plus the miner fee. */
    val leaving get() = amount + fee
}

enum class PlanError { NoCoins, NotEnough, AmountTooSmall, FeeRateOutOfRange }

sealed interface PlanResult {
    data class Ready(val plan: SpendPlan) : PlanResult
    data class Failed(val error: PlanError) : PlanResult
}

object SpendPlanner {
    /** Outputs below this are not relayed for Taproot, so smaller change goes to the fee. */
    val dust = Sats(330)
    val feeRates = 1L..1_000L

    /** Estimated size of a key-path Taproot spend, rounded up. Half-vbytes keep it in integers. */
    fun vsize(inputs: Int, outputs: Int): Long = (21L + 115L * inputs + 86L * outputs + 1) / 2

    /**
     * Plans a payment of [amount], or of everything when [amount] is null.
     *
     * With [useAll] every coin given is spent, which is what choosing coins by hand means.
     * Otherwise the largest coins are added until the payment is covered.
     */
    fun plan(coins: List<Coin>, amount: Sats?, feeRate: Long, useAll: Boolean): PlanResult {
        if (feeRate !in feeRates) return PlanResult.Failed(PlanError.FeeRateOutOfRange)
        if (coins.isEmpty()) return PlanResult.Failed(PlanError.NoCoins)
        if (amount == null) return sendAll(coins, feeRate)
        if (amount < dust) return PlanResult.Failed(PlanError.AmountTooSmall)

        val sorted = coins.sortedByDescending { it.amount }
        val candidates = if (useAll) listOf(sorted) else sorted.indices.map { sorted.take(it + 1) }
        return candidates.firstNotNullOfOrNull { cover(it, amount, feeRate) }
            ?.let { PlanResult.Ready(it) }
            ?: PlanResult.Failed(PlanError.NotEnough)
    }

    private fun cover(inputs: List<Coin>, amount: Sats, feeRate: Long): SpendPlan? {
        val available = inputs.map { it.amount }.total() - amount
        val sizeWithChange = vsize(inputs.size, 2)
        val change = available - Sats(sizeWithChange * feeRate)
        if (change >= dust) {
            return SpendPlan(inputs, amount, change, available - change, feeRate, sizeWithChange)
        }
        val size = vsize(inputs.size, 1)
        if (available < Sats(size * feeRate)) return null
        return SpendPlan(inputs, amount, Sats.Zero, available, feeRate, size)
    }

    private fun sendAll(coins: List<Coin>, feeRate: Long): PlanResult {
        val size = vsize(coins.size, 1)
        val fee = Sats(size * feeRate)
        val amount = coins.map { it.amount }.total() - fee
        if (amount < dust) return PlanResult.Failed(PlanError.NotEnough)
        return PlanResult.Ready(SpendPlan(coins, amount, Sats.Zero, fee, feeRate, size))
    }
}
