package app.phalanx.dojo

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

/** Where the same Soroban as [ONION] announces itself. */
private const val SELF = "mempoolhqx4isw62xs7abwphsq7ldayuidyx2v2oethdhhj6mlo2r6ad.onion"
private const val FAR = "rwijn27ypfktrhsyrfnob66sjdgpyw6cvlk3ijzyzpj6w36emyk5x5ad.onion"

class SorobanTest {
    @get:Rule val onion = FakeOnion()
    private val soroban = Soroban(SorobanAddress.of("http://$ONION/rpc", "nodes")!!, onion.tor)
    private val boards = mutableMapOf<Pair<String, String>, List<String>>()
    private var isJoined = true

    init {
        onion.respond = ::respond
        boards[ONION to "nodes"] = listOf(
            """{"version":"0.4.2","url":"http://$SELF"}""", """{"version":"0.4.2","url":"http://$FAR"}""", "junk", """{"url":"http://example.com/"}""",
        )
    }

    private fun respond(request: RecordedRequest): MockResponse {
        assertEquals("/rpc", request.path)
        val host = request.getHeader("Host")!!.replace(SELF, ONION)
        val call = json.parseToJsonElement(request.body.readUtf8()).jsonObject
        val note = call["params"]!!.jsonArray.single().jsonObject
        val board = note["Name"]!!.jsonPrimitive.content
        val result = if (call["method"]!!.jsonPrimitive.content == "directory.Add") {
            for (each in if (isJoined) listOf(ONION, FAR) else listOf(ONION)) {
                boards.merge(each to board, listOf(note["Entry"]!!.jsonPrimitive.content), List<String>::plus)
            }
            """{"Status":"success"}"""
        } else {
            """{"Name":"$board","Entries":[${boards[host to board].orEmpty().joinToString { "\"" + it.replace("\"", "\\\"") + "\"" }}]}"""
        }
        return MockResponse().setBody("""{"result":$result,"error":null,"id":1}""")
    }

    @Test
    fun `a note can be read back`() = assertNull(problemOf { soroban.check() })

    @Test
    fun `a soroban that loses notes fails the check`() {
        onion.respond = { respond(it).also { boards.clear() } }
        assertEquals(Problem.BadAnswer, problemOf { soroban.check() })
    }

    @Test
    fun `notes are looked for on another dojo`() = runBlocking {
        assertEquals(Reach.Arrives, soroban.checkReach())
        assertEquals(setOf(ONION, SELF, FAR), onion.connections.map { it.host }.toSet())
    }

    @Test
    fun `a cut-off soroban is noticed although it reports success`() = runBlocking {
        isJoined = false
        assertEquals(Reach.DoesNotArrive, soroban.checkReach(500.milliseconds))
    }

    @Test
    fun `without others there is nothing to compare`() = runBlocking {
        boards[ONION to "nodes"] = listOf("""{"url":"http://$SELF"}""")
        assertEquals("only itself, at its other address", Reach.NoOthers, soroban.checkReach())
        boards.clear()
        assertEquals(Reach.NoOthers, soroban.checkReach())
    }
}
