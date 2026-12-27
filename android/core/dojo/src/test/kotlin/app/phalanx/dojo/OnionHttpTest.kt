package app.phalanx.dojo

import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

class OnionHttpTest {
    @get:Rule val onion = FakeOnion()
    private val http = OnionHttp(onion.tor)
    private val url = "http://$ONION/a".toHttpUrl()

    @Test
    fun `tor gets the host name, not an address`() {
        assertEquals(null, problemOf { http.send(url) })
        assertEquals(listOf(ONION to 80), onion.connections.map { it.host to it.port })
    }

    @Test
    fun `nothing is sent while tor is off`() {
        assertEquals(Problem.TorOff, problemOf { OnionHttp { null }.send(url) })
        assertTrue(onion.connections.isEmpty())
    }

    @Test
    fun `only onion addresses are contacted`() {
        for (address in listOf("http://example.com/", "http://127.0.0.1/", "https://$ONION/", "http://${ONION.replace('d', 'e')}/")) {
            assertEquals(address, Problem.BadAnswer, problemOf { http.send(address.toHttpUrl()) })
        }
        assertTrue(onion.connections.isEmpty())
    }

    @Test
    fun `a failure is retried once, on new circuits, at the same address`() {
        onion.refusals = 1
        assertEquals(null, problemOf { http.send(url) })
        val (first, second) = onion.connections
        assertNotEquals(first.user, second.user)
        assertEquals(first.host, second.host)

        onion.refusals = 9
        http.close()
        onion.connections.clear()
        assertEquals(Problem.Unreachable, problemOf { http.send(url) })
        assertEquals(setOf(ONION), onion.connections.map { it.host }.toSet())
        assertEquals(2, onion.connections.map { it.user }.toSet().size)
    }

    @Test
    fun `two services never share circuits`() {
        problemOf { http.send(url) }
        problemOf { OnionHttp(onion.tor).send(url) }
        assertEquals(2, onion.connections.map { it.user }.toSet().size)
    }

    @Test
    fun `redirects are not followed`() {
        onion.respond = { MockResponse().setResponseCode(302).setHeader("Location", "http://example.com/") }
        assertEquals(null, problemOf { assertEquals(302, http.send(url).code) })
        assertEquals(1, onion.requests.size)
    }

    @Test
    fun `silence and oversized answers are errors`() {
        onion.respond = { MockResponse().setBody("x".repeat(50)) }
        assertEquals(Problem.TooLarge, problemOf { http.send(url, maxBytes = 49) })
        onion.respond = { MockResponse().setHeadersDelay(5, java.util.concurrent.TimeUnit.SECONDS) }
        assertEquals(Problem.TimedOut, problemOf { http.send(url, timeout = 300.milliseconds) })
    }
}
