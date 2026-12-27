package app.phalanx.model

import org.junit.Assert.assertEquals
import org.junit.Test

class MockPepehashTest {
    private fun look(paymentCode: String) =
        with(MockPepehash(paymentCode)) { listOf(background, skin, armour, headwear, eyes, mouth) }

    @Test
    fun `a payment code always gives the same picture`() {
        val code = DemoText.paymentCode("alice")
        assertEquals(look(code), look(code))
    }

    @Test
    fun `sample people look different from each other`() {
        val state = SampleData.load(Scenario.Busy, now = 1_800_000_000_000)
        val codes = (state.contacts.map { it.id } + Member.YOU).map(state::paymentCode).distinct()
        assertEquals(codes.size, codes.map(::look).distinct().size)
    }

    @Test
    fun `members keep the payment code of their contact`() {
        val state = SampleData.load(Scenario.Standard, now = 1_800_000_000_000)
        assertEquals(state.identity!!.paymentCode, state.paymentCode(Member.YOU))
        state.contacts.forEach { assertEquals(it.paymentCode, state.paymentCode(it.id)) }
    }
}
