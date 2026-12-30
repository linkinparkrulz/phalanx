package app.phalanx.dojo

import io.matthewnelson.kmp.tor.runtime.core.net.OnionAddress.V3.Companion.toOnionAddressV3OrNull
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import java.io.IOException
import java.io.InterruptedIOException
import java.net.InetSocketAddress
import java.net.Proxy
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration

internal class Answer(val code: Int, val version: String?, val location: String?, val body: ByteArray) {
    val isOk get() = code in 200..299

    inline fun <reified T> read(): T? = decode(body.decodeToString())

    /** [read], for an answer that has to be right. */
    inline fun <reified T> require(): T = if (isOk) read<T>() ?: fail(Problem.BadAnswer) else fail(Problem.ServerError(code))
}

internal val json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

internal inline fun <reified T> decode(text: String): T? = try {
    json.decodeFromString<T>(text)
} catch (_: IllegalArgumentException) {
    null
} catch (_: StackOverflowError) {
    null
}

/** An address of an onion service, with nothing extra in it. Null for anything else, including a mistyped one. */
internal fun onionUrl(text: String): HttpUrl? {
    val url = text.trim().toHttpUrlOrNull() ?: return null
    val isPlain = url.scheme == "http" && url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null
    val isOnion = url.host.endsWith(".onion") && url.host.toOnionAddressV3OrNull() != null
    return url.takeIf { isPlain && isOnion }
}

/**
 * Requests to onion services, through Tor or not at all. [tor] gives the address of Tor's SOCKS port, or null while Tor
 * isn't connected; then nothing is sent. Onion connections are already encrypted end to end, so the scheme is http.
 */
internal class OnionHttp(private val tor: () -> InetSocketAddress?) {
    private class Route(val tor: InetSocketAddress, val client: OkHttpClient)

    private var route: Route? = null

    @Synchronized
    private fun route(): Route {
        val address = tor() ?: fail(Problem.TorOff)
        route?.let { if (it.tor == address) return it else leave(it) }
        val socks = TorSocks(address)
        val client = base.newBuilder().dns(socks.dns).socketFactory(socks.socketFactory).connectionPool(ConnectionPool()).build()
        return Route(address, client).also { route = it }
    }

    @Synchronized
    private fun leave(old: Route) {
        if (route === old) route = null
        old.client.connectionPool.evictAll()
    }

    fun close() = synchronized(this) { route?.let(::leave) }

    /**
     * Sends to [url], and once more on new Tor circuits if that fails: the first circuit after a start can hang. Only
     * for requests that are harmless to repeat, which all of Dojo's, Soroban's and PayNym's here are.
     */
    suspend fun send(
        url: HttpUrl,
        body: RequestBody? = null,
        token: String? = null,
        headers: Map<String, String> = emptyMap(),
        maxBytes: Int = MAX_BYTES,
        timeout: Duration = 60.seconds,
    ): Answer {
        if (onionUrl(url.newBuilder().query(null).build().toString()) == null) fail(Problem.BadAnswer)
        val request = Request.Builder().url(url).apply {
            if (body != null) post(body)
            if (token != null) header("Authorization", "Bearer $token")
            headers.forEach(::header)
        }.build()
        return try {
            attempt(request, maxBytes, timeout)
        } catch (e: DojoException) {
            if (e.problem != Problem.Unreachable && e.problem != Problem.TimedOut) throw e
            attempt(request, maxBytes, timeout)
        }
    }

    private suspend fun attempt(request: Request, maxBytes: Int, timeout: Duration): Answer {
        val route = route()
        val client = route.client.newBuilder()
            .callTimeout(timeout.toJavaDuration())
            .connectTimeout(timeout.toJavaDuration())
            .readTimeout(timeout.toJavaDuration())
            .build()
        try {
            return client.newCall(request).await(maxBytes)
        } catch (e: IOException) {
            leave(route)
            throw e as? DojoException ?: DojoException(if (e.isTimeout()) Problem.TimedOut else Problem.Unreachable)
        }
    }

    private fun IOException.isTimeout() = this is InterruptedIOException || message == "timeout" || message == "Canceled"

    private suspend fun Call.await(maxBytes: Int) = suspendCancellableCoroutine { waiting ->
        waiting.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = waiting.resumeWithException(e)

            override fun onResponse(call: Call, response: Response) {
                val answer = try {
                    response.use {
                        val source = it.body!!.source()
                        if (source.request(maxBytes + 1L)) fail(Problem.TooLarge)
                        val version = it.header("X-Dojo-Version")?.takeIf(VERSION::matches)
                        Answer(it.code, version, it.header("Location"), source.readByteArray())
                    }
                } catch (e: IOException) {
                    return waiting.resumeWithException(e)
                }
                waiting.resume(answer)
            }
        })
    }

    companion object {
        private val base = OkHttpClient.Builder()
            // The socket factory reaches Tor. Without this, the phone's own proxy settings would apply on top.
            .proxy(Proxy.NO_PROXY)
            // A server must not send the API key or a transaction somewhere else.
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
        private const val MAX_BYTES = 4 * 1024 * 1024
        private val VERSION = Regex("[0-9A-Za-z.+-]{1,24}")
    }
}
