package app.phalanx.dojo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PairingTest {
    private fun read(url: String, type: String = "dojo.api", key: String = "k") =
        Pairing.read("""{"pairing":{"type":"$type","apikey":"$key","url":"$url"},"explorer":{"url":null}}""")

    private fun fault(result: Pairing.Result) = (result as? Pairing.Invalid)?.fault

    @Test
    fun `a pairing survives being stored`() {
        val pairing = pairing("http://$ONION/test/v2/")
        val again = (Pairing.read(pairing.export()) as Pairing.Valid).pairing
        assertEquals("http://$ONION/test/v2", again.url.toString())
        assertEquals("key1", again.apiKey)
        assertEquals("dojoba…u2yd.onion", again.label)
    }

    @Test
    fun `the key and address are not printed`() {
        assertFalse(pairing().toString().contains("key1") || pairing().toString().contains("onion"))
    }

    @Test
    fun `text that is not a pairing is refused`() {
        listOf("", "hello", "{}", "[1]", """{"pairing":null}""", """{"pairing":{"type":"dojo.api"}}""", "[".repeat(4000), " ".repeat(5000))
            .forEach { assertEquals(it.take(30), Pairing.Fault.NotPairing, fault(Pairing.read(it))) }
        assertEquals(Pairing.Fault.NotPairing, fault(read("http://$ONION/v2", type = "other")))
        assertEquals(Pairing.Fault.NotPairing, fault(read("http://$ONION/v2", key = "")))
        assertEquals(Pairing.Fault.NotPairing, fault(read("http://$ONION/v2", key = "a\\nb")))
    }

    @Test
    fun `only a well-formed onion address is accepted`() {
        val typo = ONION.replaceFirst("dojobay", "dojobat")
        listOf(
            "http://example.com/test/v2", "http://192.168.1.5/test/v2", "https://$ONION/test/v2", "http://$typo/test/v2",
            "http://$ONION.example.com/v2", "http://user:pass@$ONION/v2", "http://$ONION/v2?x=1", "http://$ONION/v2#x", "nonsense",
        ).forEach { assertEquals(it, Pairing.Fault.NotOnion, fault(read(it))) }
    }
}
