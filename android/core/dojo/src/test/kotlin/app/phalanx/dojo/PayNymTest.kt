package app.phalanx.dojo

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PayNymTest {
    @get:Rule val onion = FakeOnion()
    private val host = PayNym.ADDRESS.toHttpUrl().host
    private val payNym = PayNym(PayNym.ADDRESS.toHttpUrl(), onion.tor)
    private val code = DojoBay.OPERATOR
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2)
    private var nym = answer("+alice", code)
    private var pictures = mapOf("/$code/avatar" to file(png))

    init {
        onion.respond = { if (it.method == "POST") MockResponse().setBody(nym) else pictures[it.path] ?: MockResponse().setResponseCode(404) }
    }

    private fun answer(name: String, code: String) = """{"nymID":"x","nymName":"$name","codes":[{"claimed":true,"code":"$code"}],"followers":[{}]}"""

    private fun file(bytes: ByteArray) = MockResponse().setBody(Buffer().write(bytes))

    private fun redirect(to: String) = MockResponse().setResponseCode(302).setHeader("Location", to)

    private fun find(code: String = this.code) = runBlocking { payNym.find(code) }

    @Test
    fun `finds the name and picture of a payment code`() {
        val profile = find()
        assertEquals("+alice", profile.name)
        assertArrayEquals(png, profile.picture)
        val question = onion.requests.single { it.method == "POST" }
        assertEquals("/api/v1/nym", question.path)
        assertEquals("""{"nym":"$code"}""", question.body.readUtf8())
        assertEquals(setOf(host), onion.connections.map { it.host }.toSet())
    }

    @Test
    fun `a name counts only if it belongs to that code and looks like one`() {
        nym = answer("alice", code)
        assertEquals("+alice", find().name)
        for (wrong in listOf(answer("+alice", "PM8Tother"), answer("+al\u202Eice", code), answer("", code), "[]", "{}")) {
            nym = wrong
            assertNull(wrong, find().name)
        }
    }

    @Test
    fun `a picture may move once, within the same site`() {
        val path = "/$code/avatar"
        pictures = mapOf(path to redirect("/a.png"), "/a.png" to file(png))
        assertArrayEquals(png, find().picture)
        pictures = mapOf(path to redirect("/a"), "/a" to redirect("/b"), "/b" to file(png))
        assertNull(find().picture)
        for (elsewhere in listOf("http://$ONION/a.png", "https://$host/a.png", "http://$host:81/a.png", "http://example.com/a.png")) {
            pictures = mapOf(path to redirect(elsewhere), "/a.png" to file(png))
            assertNull(elsewhere, find().picture)
        }
        assertEquals(setOf(host to 80), onion.connections.map { it.host to it.port }.toSet())
    }

    @Test
    fun `other files are not pictures`() {
        for (file in listOf(file("GIF89a....".toByteArray()), file(png.copyOf(8)), file(png + ByteArray(PayNym.MAX_PICTURE_BYTES)))) {
            pictures = mapOf("/$code/avatar" to file)
            assertNull(find().picture)
            assertEquals("+alice", find().name)
        }
    }

    @Test
    fun `asks nothing for a wrong code or while tor is off`() {
        assertNull(find("PM8T" + "J".repeat(112)).name)
        val off = runBlocking { PayNym(PayNym.ADDRESS.toHttpUrl()) { null }.find(code) }
        assertNull(off.name)
        assertNull(off.picture)
        assertTrue(onion.connections.isEmpty())
    }
}
