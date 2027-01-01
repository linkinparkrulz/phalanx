package app.phalanx.proposals

import app.phalanx.dojo.LocalDojo
import app.phalanx.signer.Chain
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.time.Duration.Companion.seconds

/**
 * Three phones pay from their wallet through a real Dojo, over a private Tor network, and Bitcoin Core accepts it. It runs
 * only after infrastructure/dojo-test/start.sh, with DOJO_TEST set to its folder.
 */
class LocalDojoPaymentTest {
    @Test fun `a shared wallet receives, pays, and pays again from its change`() = runBlocking {
        assumeTrue("Needs infrastructure/dojo-test", LocalDojo.isThere)
        val local = LocalDojo()
        val phones = Phones()
        try {
            local.start()
            val dojo = DojoBitcoin(local.dojo())
            val (id, people, address) = phones.make()
            val (alice, bob, charlie) = people

            suspend fun Phones.Phone.coins(what: (Coins) -> Boolean) = withTimeout(90.seconds) {
                while (true) {
                    payments.refresh(id, dojo)
                    payments.wallets.value.getValue(id).coins!!.takeIf(what)?.let { return@withTimeout it }
                    delay(1.seconds)
                }
                @Suppress("UNREACHABLE_CODE") error("never")
            }
            // As in the app, the Dojo hears of the wallet before anybody pays it. See "Payments before the first lookup" in
            // docs/dojo-connection.md for what happens otherwise.
            alice.coins { it.isUnused }
            local.ctl("pay", address, "0.001")
            assertEquals(0L, alice.coins { it.total == 100_000L }.spendable)
            local.ctl("mine", "1")
            val before = alice.coins { it.spendable == 100_000L }
            assertTrue(before.feeRate >= 1)
            assertTrue(before.receiveAddress != address)

            suspend fun pay(from: Phones.Phone, with: Phones.Phone, sats: Long): String {
                val shop = local.ctl("address")
                val offer = from.payments.offer(id, Draft(shop, sats, before.feeRate, listOf(from.id.value, with.id.value)))
                val payment = from.payments.propose(id, offer)
                with.until(id, payment, PaymentStage.ASKS_ME)
                with.payments.approve(id, payment)
                val signed = from.until(id, payment, PaymentStage.SIGNED)
                from.payments.send(id, payment, dojo)
                from.payments.send(id, payment, dojo)
                assertTrue("Bitcoin Core took it", signed.proposal.txid in local.ctl("bitcoin", "getrawmempool"))
                with.until(id, payment, PaymentStage.SENT)
                println("Paid $sats sats with a fee of ${offer.quote.feeSats} in ${signed.proposal.txid}")
                return signed.proposal.txid
            }
            val first = pay(alice, bob, 30_000)
            val change = charlie.coins { all -> all.list.singleOrNull()?.coin?.chain == Chain.CHANGE }
            assertEquals(first, change.list.single().coin.txid)
            val second = pay(charlie, alice, 20_000)
            local.ctl("mine", "1")
            val last = bob.coins { all -> all.list.singleOrNull()?.let { it.coin.txid == second && it.confirmations > 0 } == true }
            assertTrue("${last.total}", last.total in 40_000L..49_900L)
            // The Dojo's history explains the whole balance.
            assertEquals(listOf(second, first), last.history.dropLast(1).map { it.txid })
            assertEquals(100_000L, last.history.last().sats)
            assertEquals(last.total, last.history.sumOf { it.sats })
            assertTrue(!last.missesHistory && last.history.all { it.block != null && it.time > 0 })
        } finally {
            phones.close()
            local.stop()
        }
    }
}
