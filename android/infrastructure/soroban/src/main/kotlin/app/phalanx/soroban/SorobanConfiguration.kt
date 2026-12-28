package app.phalanx.soroban

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

class SorobanConfiguration(
    /** Part of every board's name, so that people on different networks never meet. */
    val network: String,
    /** Ashigaru polls for its longest kind of message every 15 seconds, and for its shortest every 3. */
    val pollEvery: Duration = 5.seconds,
)

/** Sends one JSON request to one Soroban relay's /rpc page, and returns its answer. Throws an IOException if that fails. */
fun interface SorobanHttp {
    suspend fun post(json: String): String
}

/** The way to each relay by its address. Null if the text isn't an address. */
fun interface SorobanRelays {
    fun at(address: String): SorobanHttp?
}
