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
    /** Every sample recipient is a Taproot address. */
    private val recipient = ScriptType.Taproot
    val feeRates = 1L..1_000L

    /** Estimated size, rounded up, of paying one recipient, with or without change to the same account. */
    fun vsize(inputs: Int, hasChange: Boolean, script: ScriptType = ScriptType.Taproot): Long {
        val change = if (hasChange) script.outputSize else 0
        return (21L + script.inputSize * inputs + recipient.outputSize + change + 1) / 2
    }

    /**
     * Plans a payment of [amount], or of everything when [amount] is null.
     *
     * With [useAll] every coin given is spent, which is what choosing coins by hand means.
     * Otherwise the largest coins are added until the payment is covered.
     */
    fun plan(
        coins: List<Coin>, amount: Sats?, feeRate: Long, useAll: Boolean, script: ScriptType = ScriptType.Taproot,
    ): PlanResult {
        if (feeRate !in feeRates) return PlanResult.Failed(PlanError.FeeRateOutOfRange)
        if (coins.isEmpty()) return PlanResult.Failed(PlanError.NoCoins)
        if (amount == null) return sendAll(coins, feeRate, script)
        if (amount < recipient.dust) return PlanResult.Failed(PlanError.AmountTooSmall)

        val sorted = coins.sortedByDescending { it.amount }
        val candidates = if (useAll) listOf(sorted) else sorted.indices.map { sorted.take(it + 1) }
        return candidates.firstNotNullOfOrNull { cover(it, amount, feeRate, script) }
            ?.let { PlanResult.Ready(it) }
            ?: PlanResult.Failed(PlanError.NotEnough)
    }

    private fun cover(inputs: List<Coin>, amount: Sats, feeRate: Long, script: ScriptType): SpendPlan? {
        val available = inputs.map { it.amount }.total() - amount
        val sizeWithChange = vsize(inputs.size, hasChange = true, script)
        val change = available - Sats(sizeWithChange * feeRate)
        if (change >= script.dust) {
            return SpendPlan(inputs, amount, change, available - change, feeRate, sizeWithChange)
        }
        val size = vsize(inputs.size, hasChange = false, script)
        if (available < Sats(size * feeRate)) return null
        return SpendPlan(inputs, amount, Sats.Zero, available, feeRate, size)
    }

    private fun sendAll(coins: List<Coin>, feeRate: Long, script: ScriptType): PlanResult {
        val size = vsize(coins.size, hasChange = false, script)
        val fee = Sats(size * feeRate)
        val amount = coins.map { it.amount }.total() - fee
        if (amount < recipient.dust) return PlanResult.Failed(PlanError.NotEnough)
        return PlanResult.Ready(SpendPlan(coins, amount, Sats.Zero, fee, feeRate, size))
    }
}
