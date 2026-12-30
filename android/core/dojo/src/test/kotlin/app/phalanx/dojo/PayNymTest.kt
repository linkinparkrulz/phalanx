package app.phalanx.dojo

import fr.acinq.bitcoin.Base58Check
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    private var post: (RecordedRequest) -> MockResponse = { MockResponse().setBody(nym) }
    private var pictures = mapOf("/$code/avatar" to file(png))

    init {
        onion.respond = { if (it.method == "POST") post(it) else pictures[it.path] ?: MockResponse().setResponseCode(404) }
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
        assertEquals("/api/v1/nym?compact=true", question.path)
        assertEquals("""{"nym":"$code"}""", question.body.readUtf8())
        assertEquals(setOf(host), onion.connections.map { it.host }.toSet())
    }

    @Test
    fun `a name counts only if it belongs to that code and looks like one`() {
        nym = answer("alice", code)
        assertEquals("+alice", find().name)
        for (wrong in listOf(answer("+alice", "PM8Tother"), answer("+al\u202Eice", code), answer("", code), answer("+alice", code).replace("true", "false"), "[]", "{}")) {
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

    @Test
    fun `says whether a missing part is certain`() {
        post = { MockResponse().setResponseCode(404) }
        assertTrue(find().isComplete)
        assertNull(find().name)
        post = { MockResponse().setResponseCode(500) }
        assertFalse(find().isComplete)
        post = { MockResponse().setBody(nym) }
        pictures = mapOf("/$code/avatar" to MockResponse().setResponseCode(503))
        assertFalse(find().isComplete)
        assertEquals("+alice", find().name)
    }

    @Test
    fun `a code that isn't listed has a preview`() {
        pictures = mapOf("/preview/$code" to file(png))
        assertArrayEquals(png, find().picture)
    }

    private fun search(name: String) = runBlocking { payNym.search(name) }

    @Test
    fun `finds the code behind a name`() {
        assertEquals(FoundPayNym("+alice", code), search("+Alice"))
        assertEquals("""{"nym":"+Alice"}""", onion.requests.single().body.readUtf8())
        // It may know names without their plus.
        post = { if ("+" in it.body.readUtf8()) MockResponse().setResponseCode(404) else MockResponse().setBody(nym) }
        assertEquals(code, search("+alice")?.code)
        nym = answer("+alice", segwit(code))
        assertEquals(code, search("alice")?.code)
    }

    @Test
    fun `another name, an unclaimed one or a wrong code isn't a find`() {
        for (wrong in listOf(answer("+alice2", code), answer("+alice", code).replace("true", "false"), answer("+alice", "PM8Tother"))) {
            nym = wrong
            assertNull(wrong, search("+alice"))
        }
        post = { MockResponse().setResponseCode(404) }
        assertNull(search("+alice"))
        onion.requests.clear()
        assertNull(search("+al ice"))
        assertTrue(onion.requests.isEmpty())
        post = { MockResponse().setResponseCode(500) }
        assertEquals(Problem.ServerError(500), problemOf { payNym.search("+alice") })
    }

    /** Lists a code as the real one does, as far as its documents and Ashigaru's code tell. */
    private inner class Directory(var isClaimed: Boolean = false, val refused: Set<String> = emptySet(), val tokens: List<String> = listOf("first.a-b_c", "second")) {
        val log = mutableListOf<String>()
        private var given = 0

        fun answer(request: RecordedRequest): MockResponse {
            val page = request.requestUrl!!.encodedPath.removePrefix("/api/v1/")
            val token = request.getHeader("auth-token")
            log += listOfNotNull(page, token).joinToString(" ")
            return when (page) {
                "create", "token" -> MockResponse().setBody("""{"claimed":$isClaimed,"token":"${tokens[given++]}"}""")
                "claim" -> if (token in refused || """{"signature":"signed $token"}""" != request.body.readUtf8()) MockResponse().setResponseCode(401)
                else MockResponse().setBody("""{"claimed":"$code"}""").also { isClaimed = true }
                else -> MockResponse().setBody("""{"nymName":"+quiet-frog1","codes":[{"claimed":$isClaimed,"code":"$code"}]}""")
            }
        }
    }

    private fun claim(directory: Directory): String {
        post = directory::answer
        return runBlocking { payNym.claim(code) { "signed $it" } }
    }

    @Test
    fun `claims a code with its key`() {
        val new = Directory()
        assertEquals("+quiet-frog1", claim(new))
        assertEquals(listOf("create", "claim first.a-b_c", "nym"), new.log)
        val known = Directory(isClaimed = true)
        assertEquals("+quiet-frog1", claim(known))
        assertEquals(listOf("create", "nym"), known.log)
    }

    @Test
    fun `takes a new token if the first one is refused`() {
        val directory = Directory(refused = setOf("first.a-b_c"))
        assertEquals("+quiet-frog1", claim(directory))
        assertEquals(listOf("create", "claim first.a-b_c", "nym", "token", "claim second", "nym"), directory.log)
        val stubborn = Directory(refused = setOf("first.a-b_c", "second"))
        assertEquals(Problem.ServerError(401), problemOf { claim(stubborn) })
    }

    @Test
    fun `signs nothing but a plain token`() {
        for (token in listOf("auth47://abc?r=x", "two words", "line\\nbreak", "")) {
            val directory = Directory(tokens = listOf(token))
            post = directory::answer
            assertEquals(token, Problem.BadAnswer, problemOf { payNym.claim(code) { error("signed $it") } })
            assertEquals(listOf("create"), directory.log)
        }
    }

    @Test
    fun `a name is written with its plus`() {
        for (name in listOf("+alice", "+quiet-frog1")) assertTrue(PayNym.isName(name))
        for (other in listOf("alice", "+", "+a b", "+" + "a".repeat(65), code)) assertFalse(PayNym.isName(other))
    }

    /** With the mark that Samourai and Ashigaru add for segwit payments. */
    private fun segwit(code: String): String {
        val (prefix, data) = Base58Check.decode(code)
        return Base58Check.encode(prefix, data.also { it[67] = 1 })
    }

    @Test
    fun `lists whom a PayNym follows`() {
        nym = """{"nymName":"+bob","codes":[],"followers":[{"code":"x"}],"following":[{"code":"${segwit(code)}","nymId":"1","nymName":"+alice","segwit":true},
            {"code":"$code","nymName":"+alice"},{"code":"PM8Twrong","nymName":"+eve"},{"code":"$code","nymName":"+e ve"},{"nymName":"+no"}]}"""
        assertEquals(listOf(FoundPayNym("+alice", code)), runBlocking { payNym.follows(code) })
        assertEquals("/api/v1/nym", onion.requests.single().path)
        post = { MockResponse().setResponseCode(404) }
        assertTrue(runBlocking { payNym.follows(code) }.isEmpty())
    }

    @Test
    fun `follows and unfollows with the key`() {
        // Any other code will do. Keys don't matter to the directory's stand-in.
        val me = Base58Check.decode(code).let { (prefix, data) -> Base58Check.encode(prefix, data.also { it[40] = 1 }) }
        var isFollowing = false
        var refuses = false
        val log = mutableListOf<String>()
        post = { request ->
            val page = request.requestUrl!!.encodedPath.removePrefix("/api/v1/")
            val body = request.body.readUtf8()
            log += page
            when (page) {
                "token" -> MockResponse().setBody("""{"token":"t.1"}""").also { assertEquals("""{"code":"$me"}""", body) }
                "nym" -> MockResponse().setBody("""{"nymName":"+me","codes":[],"following":[${if (isFollowing) """{"code":"$code","nymName":"+alice"}""" else ""}]}""")
                else -> {
                    assertEquals("""{"target":"$code","signature":"signed t.1"}""", body)
                    assertEquals("t.1", request.getHeader("auth-token"))
                    if (refuses) MockResponse().setResponseCode(400) else MockResponse().setBody("{}").also { isFollowing = page == "follow" }
                }
            }
        }
        fun follow(isOn: Boolean) = runBlocking { payNym.follow(me, code, isOn) { "signed $it" } }
        assertEquals(listOf(FoundPayNym("+alice", code)), follow(true))
        assertEquals(listOf("token", "follow", "nym"), log)
        assertTrue(follow(false).isEmpty())
        refuses = true
        assertTrue("already so", follow(false).isEmpty())
        assertEquals(Problem.ServerError(400), problemOf { follow(true) })
    }
}
