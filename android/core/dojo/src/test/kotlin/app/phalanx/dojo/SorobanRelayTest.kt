package app.phalanx.dojo

import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class SorobanRelayTest {
    @get:Rule val onion = FakeOnion()

    @Test fun `reads addresses with and without the page`() {
        for (text in listOf("http://$ONION", ONION, " http://$ONION/ ", "http://$ONION/rpc")) {
            assertEquals("http://$ONION/rpc", SorobanRelay.text(SorobanRelay.address(text)!!))
        }
        assertEquals("http://$ONION/test/soroban/rpc", SorobanRelay.text(SorobanRelay.address("http://$ONION/test/soroban/rpc")!!))
        assertEquals("http://$ONION:4242/rpc", SorobanRelay.text(SorobanRelay.address("$ONION:4242")!!))
        for (text in listOf("", "http://example.com", "https://$ONION", ONION.replaceFirst('d', 'e'))) assertNull(SorobanRelay.address(text))
    }

    @Test fun `passes requests on through tor`() = runBlocking {
        onion.respond = { MockResponse().setBody("""{"id":1}""") }
        assertEquals("""{"id":1}""", SorobanRelay(SorobanRelay.address(ONION)!!, onion.tor).post("""{"a":1}"""))
        assertEquals("""{"a":1}""", onion.requests.single().body.readUtf8())
        assertEquals("/rpc", onion.requests.single().path)
        assertEquals(ONION, onion.connections.single().host)
        onion.respond = { MockResponse().setResponseCode(502) }
        assertEquals(Problem.ServerError(502), problemOf { SorobanRelay(SorobanRelay.address(ONION)!!, onion.tor).post("{}") })
    }
}
