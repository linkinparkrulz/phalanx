package app.phalanx.wallet

import app.phalanx.model.Sats
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PaymentRequestTest {
    private fun read(text: String) = PaymentRequest.read(text)?.run { address to amount }

    @Test fun `addresses and payment links`() {
        val shop = Samples.SHOP
        assertEquals(shop to null, read(shop))
        assertEquals("codes are smaller in capitals", shop to null, read(shop.uppercase()))
        assertEquals(shop to null, read("bitcoin:$shop"))
        assertEquals(shop to Sats(1_250_000), read("BITCOIN:${shop.uppercase()}?amount=0.0125&label=Coffee%20%26%20cake"))
        assertEquals(shop to null, read("bitcoin:$shop?label=Coffee"))
    }

    @Test fun `what can't be paid as it asks`() {
        val shop = Samples.SHOP
        for (text in listOf(
            "", "hello", "bitcoin:", "bitcoin:?amount=1", "bitcoin:$shop?amount=1,5", "bitcoin:$shop?amount=-1", "bitcoin:$shop?req-something=1",
            // For real Bitcoin.
            "bc1qw508d6qejxtdg4y5r3zarvary0c5xw7kv8f3t4", "bitcoin:1BvBMSEYstWetqTFn5Au4m4GFg7xJaNVN2",
        )) assertNull(text, read(text))
    }
}
