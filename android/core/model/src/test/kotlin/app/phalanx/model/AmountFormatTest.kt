package app.phalanx.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountFormatTest {
    @Test
    fun `btc always shows eight decimals`() {
        assertEquals("0.12840000", AmountFormat.format(Sats(12_840_000), Denomination.Btc))
        assertEquals("0.00000001", AmountFormat.format(Sats(1), Denomination.Btc))
        assertEquals("-1.00000330", AmountFormat.format(Sats(-100_000_330), Denomination.Btc))
        assertEquals("21000000.00000000", AmountFormat.format(Sats.Max, Denomination.Btc))
    }

    @Test
    fun `sats are grouped in thousands`() {
        assertEquals("0", AmountFormat.format(Sats.Zero, Denomination.Sats))
        assertEquals("999", AmountFormat.format(Sats(999), Denomination.Sats))
        assertEquals("-12,840,000", AmountFormat.format(Sats(-12_840_000), Denomination.Sats))
    }

    @Test
    fun `parsing is exact`() {
        // 0.29 is the classic value that floating point turns into 28999999.
        assertEquals(Sats(29_000_000), AmountFormat.parse("0.29", Denomination.Btc))
        assertEquals(Sats(50_000_000), AmountFormat.parse(".5", Denomination.Btc))
        assertEquals(Sats(100_000_000), AmountFormat.parse("1.", Denomination.Btc))
        assertEquals(Sats(12_840), AmountFormat.parse("12,840", Denomination.Sats))
    }

    @Test
    fun `anything ambiguous is refused`() {
        listOf("", ".", "1,5", "0.123456789", "-1", "1e3", "21000000.00000001", "99999999").forEach {
            assertNull(it, AmountFormat.parse(it, Denomination.Btc))
        }
        listOf("", "1.5", "1,23", "-5", "2100000000000001", "99999999999999999999").forEach {
            assertNull(it, AmountFormat.parse(it, Denomination.Sats))
        }
    }
}
