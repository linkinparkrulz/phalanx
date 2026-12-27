package app.phalanx.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpendPlannerTest {
    private fun coin(amount: Long) = Coin("c$amount", "a", Sats(amount), 1, "")
    private fun ready(result: PlanResult) = (result as PlanResult.Ready).plan
    private fun error(result: PlanResult) = (result as PlanResult.Failed).error

    @Test
    fun `sizes match a key path taproot spend`() {
        assertEquals(111, SpendPlanner.vsize(1, hasChange = false))
        assertEquals(154, SpendPlanner.vsize(1, hasChange = true))
        assertEquals(212, SpendPlanner.vsize(2, hasChange = true))
    }

    @Test
    fun `sizes follow the kind of account`() {
        // One input, a Taproot recipient and change to the same kind of account.
        assertEquals(153, SpendPlanner.vsize(1, hasChange = true, ScriptType.NativeSegwit))
        assertEquals(177, SpendPlanner.vsize(1, hasChange = true, ScriptType.NestedSegwit))
        assertEquals(236, SpendPlanner.vsize(1, hasChange = true, ScriptType.Legacy))
    }

    @Test
    fun `uses the fewest coins that cover payment and fee`() {
        val plan = ready(SpendPlanner.plan(listOf(coin(10_000), coin(50_000), coin(20_000)), Sats(40_000), 2, false))
        assertEquals(listOf(Sats(50_000)), plan.inputs.map { it.amount })
        assertEquals(Sats(308), plan.fee)
        assertEquals(Sats(9_692), plan.change)
    }

    @Test
    fun `change too small to relay goes to the fee`() {
        val plan = ready(SpendPlanner.plan(listOf(coin(10_500)), Sats(10_000), 2, false))
        assertEquals(Sats.Zero, plan.change)
        assertEquals(Sats(500), plan.fee)
    }

    @Test
    fun `chosen coins are all used`() {
        val plan = ready(SpendPlanner.plan(listOf(coin(50_000), coin(20_000)), Sats(1_000), 1, true))
        assertEquals(2, plan.inputs.size)
    }

    @Test
    fun `sending everything leaves no change`() {
        val plan = ready(SpendPlanner.plan(listOf(coin(50_000), coin(20_000)), null, 1, true))
        assertEquals(Sats.Zero, plan.change)
        assertEquals(Sats(70_000), plan.leaving)
    }

    @Test
    fun `explains why a payment can't be planned`() {
        val coins = listOf(coin(10_000))
        assertEquals(PlanError.NotEnough, error(SpendPlanner.plan(coins, Sats(10_000), 1, false)))
        assertEquals(PlanError.AmountTooSmall, error(SpendPlanner.plan(coins, Sats(329), 1, false)))
        assertEquals(PlanError.FeeRateOutOfRange, error(SpendPlanner.plan(coins, Sats(1_000), 0, false)))
        assertEquals(PlanError.NoCoins, error(SpendPlanner.plan(emptyList(), Sats(1_000), 1, false)))
        assertTrue(SpendPlanner.plan(coins, Sats(9_889), 1, false) is PlanResult.Ready)
    }
}
