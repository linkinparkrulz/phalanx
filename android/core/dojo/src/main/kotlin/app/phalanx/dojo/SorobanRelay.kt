package app.phalanx.dojo

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

/** Carries requests to one Soroban through Tor, for a client that makes its own requests and encrypts them. */
class SorobanRelay internal constructor(private val address: SorobanAddress, tor: () -> InetSocketAddress?) {
    constructor(address: SorobanAddress, tor: Tor) : this(address, tor::socks)

    private val http = OnionHttp(tor)

    fun close() = http.close()

    /** Posts [request] and returns the answer, both in JSON. */
    suspend fun post(request: String): String {
        val answer = http.send(address.url, request.toRequestBody(JSON), timeout = 30.seconds)
        if (!answer.isOk) fail(Problem.ServerError(answer.code))
        return answer.body.decodeToString()
    }

    companion object {
        private val JSON = "application/json".toMediaType()

        /** Reads a Soroban's onion address, with or without its /rpc page. Null if it isn't one. */
        fun address(text: String): SorobanAddress? {
            val url = onionUrl(text.trim().let { if ("://" in it) it else "http://$it" }) ?: return null
            return if (url.encodedPath == "/") SorobanAddress.announced(url.toString()) else SorobanAddress.of(url.toString(), null)
        }

        /** Text that [address] accepts. */
        fun text(address: SorobanAddress) = address.url.toString()

        /** The address, short enough to recognise. */
        fun label(address: SorobanAddress) = address.url.host.removeSuffix(".onion").let { "${it.take(6)}…${it.takeLast(4)}.onion" }
    }
}
