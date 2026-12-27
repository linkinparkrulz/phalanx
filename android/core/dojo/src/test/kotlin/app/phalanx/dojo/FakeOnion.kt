package app.phalanx.dojo

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.rules.ExternalResource
import java.io.DataInputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

const val ONION = "dojobayeryasshgghz537de5ckgd5hhi4z5sdeil3roeh65fwhdnu2yd.onion"

/** Stands in for Tor: a SOCKS server that takes every host name to one local web server. */
class FakeOnion : ExternalResource() {
    class Connection(val user: String, val host: String, val port: Int)

    private val socks = ServerSocket(0)
    private val web = MockWebServer()
    val connections = CopyOnWriteArrayList<Connection>()
    val requests = CopyOnWriteArrayList<RecordedRequest>()

    /** How many connections to refuse, as Tor does when an onion service is off. */
    @Volatile var refusals = 0
    var respond: (RecordedRequest) -> MockResponse = { MockResponse() }

    val tor = { InetSocketAddress("127.0.0.1", socks.localPort) }

    override fun before() {
        web.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) = respond(request).also { requests += request }
        }
        web.start()
        thread(isDaemon = true) {
            while (!socks.isClosed) {
                val client = runCatching { socks.accept() }.getOrNull() ?: break
                quietly { serve(client) }
            }
        }
    }

    override fun after() {
        socks.close()
        web.shutdown()
    }

    /** Both sides close connections at any time. */
    private fun quietly(action: () -> Unit) {
        thread(isDaemon = true) {
            try {
                action()
            } catch (_: IOException) {
            }
        }
    }

    private fun serve(client: Socket) {
        client.use { pass(it) }
    }

    private fun pass(client: Socket) {
        val input = DataInputStream(client.getInputStream())
        val out = client.getOutputStream()
        fun text() = String(ByteArray(input.readUnsignedByte()).also(input::readFully))
        input.readFully(ByteArray(3))
        out.write(byteArrayOf(5, 2))
        input.readByte()
        val user = text()
        text()
        out.write(byteArrayOf(1, 0))
        input.readFully(ByteArray(4))
        connections += Connection(user, text(), input.readUnsignedShort())
        val isRefused = synchronized(this) { (refusals > 0).also { if (it) refusals-- } }
        out.write(byteArrayOf(5, if (isRefused) 4 else 0, 0, 1, 0, 0, 0, 0, 0, 0))
        if (isRefused) return
        Socket("127.0.0.1", web.port).use { server ->
            quietly { client.getInputStream().copyTo(server.getOutputStream()) }
            server.getInputStream().copyTo(out)
        }
    }
}

fun problemOf(action: suspend () -> Unit): Problem? = try {
    kotlinx.coroutines.runBlocking { action() }
    null
} catch (e: DojoException) {
    e.problem
}

fun pairing(url: String = "http://$ONION/test/v2", key: String = "key1") =
    (Pairing.read("""{"pairing":{"type":"dojo.api","version":"1.30.0","apikey":"$key","url":"$url"}}""") as Pairing.Valid).pairing
