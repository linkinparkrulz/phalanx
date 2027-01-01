package app.phalanx.messagingtest

import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoBay
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.FoundPayNym
import app.phalanx.dojo.Listing
import app.phalanx.dojo.Pairing
import app.phalanx.dojo.PayNym
import app.phalanx.dojo.PayNymProfile
import app.phalanx.dojo.Problem
import app.phalanx.dojo.Soroban
import app.phalanx.dojo.SorobanAddress
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.Tor
import app.phalanx.dojo.TorState
import app.phalanx.proposals.Bitcoin
import app.phalanx.proposals.DojoBitcoin
import app.phalanx.soroban.SorobanHttp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/**
 * A testnet Dojo that answers. [dojo] is its pairing details, and [relay] the address of its Soroban if that
 * works too. Not every one also [findsCoins].
 */
data class Server(val name: String, val dojo: String, val relay: String?, val findsCoins: Boolean = true)

/** The way to the relays. Tests put something else in its place. */
interface Network {
    val tor: StateFlow<TorState>

    /** Returns once Tor is connected, and otherwise throws. */
    suspend fun connect()

    /** To the relay at [address]. Null if that isn't an onion address. */
    fun http(address: String): SorobanHttp?

    /** The Dojo with these pairing details, which [Pairing] has read before. */
    fun bitcoin(dojo: String): Bitcoin

    /** Tries the Dojo with these pairing details, and its Soroban. Throws if the Dojo can't be used. */
    suspend fun look(dojo: String): Server

    /** Tries the testnet Dojos on Dojo Bay and their Sorobans, and passes on each Dojo that answers. */
    fun servers(): Flow<Server>

    /** The addresses of the Sorobans that the testnet Dojos on Dojo Bay share, as far as they answer. */
    fun relays(): Flow<String>

    /** What the PayNym directory says about this payment code. */
    suspend fun payNym(code: String): PayNymProfile

    /** Who claimed the PayNym with this name. Null if nobody did. */
    suspend fun search(name: String): FoundPayNym?

    /** Lists this payment code in the public PayNym directory, and returns its name. [sign] signs the directory's token. */
    suspend fun claim(code: String, sign: (String) -> String): String

    /** Everyone whom this PayNym follows. */
    suspend fun follows(code: String): List<FoundPayNym>

    /** Follows or unfollows [target] in public, and returns everyone whom [code] then follows. */
    suspend fun follow(code: String, target: String, isOn: Boolean, sign: (String) -> String): List<FoundPayNym>
}

class TorNetwork(private val client: Tor) : Network {
    override val tor get() = client.state

    override suspend fun connect() {
        client.start()
        val end = withTimeoutOrNull(3.minutes) { tor.first { it is TorState.On || it is TorState.Stuck } }
        if (end is TorState.Stuck) throw DojoException(Problem.TorFailed(end.reason.orEmpty()))
        if (end !is TorState.On) throw DojoException(Problem.TorOff)
    }

    override fun http(address: String) = SorobanRelay.address(address)?.let { SorobanHttp(SorobanRelay(it, client)::post) }

    override fun bitcoin(dojo: String) = DojoBitcoin(Dojo((Pairing.read(dojo) as Pairing.Valid).pairing, client))

    override fun servers() = listed { look(it.pairing, it.name ?: "Unnamed") }

    override fun relays() = listed { listing ->
        val dojo = Dojo(listing.pairing, client)
        try {
            dojo.connect().soroban?.takeIf { answers(it) }?.let(SorobanRelay::text)
        } finally {
            dojo.close()
        }
    }

    /** Asks every testnet Dojo on Dojo Bay at the same time. One that doesn't work isn't passed on. */
    private fun <T : Any> listed(look: suspend (Listing) -> T?) = channelFlow {
        connect()
        val directory = DojoBay(client)
        val list = try {
            directory.list()
        } finally {
            directory.close()
        }
        coroutineScope {
            for (listing in list.testnet.filter { it.isUp }) launch {
                try {
                    look(listing)?.let { send(it) }
                } catch (_: DojoException) {
                    // The others may work.
                }
            }
        }
    }

    override suspend fun payNym(code: String) = directory { it.find(code) }

    override suspend fun search(name: String) = directory { it.search(name) }

    override suspend fun claim(code: String, sign: (String) -> String) = directory { it.claim(code, sign) }

    override suspend fun follows(code: String) = directory { it.follows(code) }

    override suspend fun follow(code: String, target: String, isOn: Boolean, sign: (String) -> String) = directory { it.follow(code, target, isOn, sign) }

    /** A new one each time, because each has its own way through Tor. Otherwise the directory would see that one phone asks for all of them. */
    private suspend fun <T> directory(action: suspend (PayNym) -> T): T {
        connect()
        val directory = PayNym(client)
        return try {
            action(directory)
        } finally {
            directory.close()
        }
    }

    override suspend fun look(dojo: String): Server {
        connect()
        return (Pairing.read(dojo) as Pairing.Valid).pairing.let { look(it, it.label) }
    }

    private suspend fun look(pairing: Pairing, name: String): Server = coroutineScope {
        val dojo = Dojo(pairing, client)
        try {
            val soroban = dojo.connect().soroban
            val findsCoins = async { dojo.findsCoins() }
            val relay = soroban?.takeIf { answers(it) }
            Server(name, pairing.export(), relay?.let(SorobanRelay::text), findsCoins.await())
        } finally {
            dojo.close()
        }
    }

    private suspend fun answers(address: SorobanAddress): Boolean {
        val soroban = Soroban(address, client)
        return try {
            soroban.check()
            true
        } catch (_: DojoException) {
            false
        } finally {
            soroban.close()
        }
    }
}
