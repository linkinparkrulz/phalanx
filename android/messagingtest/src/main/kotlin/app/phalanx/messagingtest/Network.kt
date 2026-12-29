package app.phalanx.messagingtest

import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoBay
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Pairing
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
 * A testnet Dojo that its owner shares on Dojo Bay. [dojo] is its pairing details, and [relay] the address of its Soroban if that
 * works too. Not every Dojo that answers also [findsCoins].
 */
data class Server(val name: String, val dojo: String, val relay: String?, val findsCoins: Boolean = true)

/** The way to the relays. Tests put something else in its place. */
interface Network {
    val tor: StateFlow<TorState>

    /** Returns once Tor is connected, and otherwise throws. */
    suspend fun connect()

    /** To the relay at [address], which [SorobanRelay] has read before. */
    fun http(address: String): SorobanHttp

    /** The Dojo with these pairing details, which [Pairing] has read before. */
    fun bitcoin(dojo: String): Bitcoin

    /** Tries the testnet Dojos on Dojo Bay and their Sorobans, and passes on each Dojo that answers. */
    fun servers(): Flow<Server>
}

class TorNetwork(private val client: Tor) : Network {
    override val tor get() = client.state

    override suspend fun connect() {
        client.start()
        val end = withTimeoutOrNull(3.minutes) { tor.first { it is TorState.On || it is TorState.Stuck } }
        if (end is TorState.Stuck) throw DojoException(Problem.TorFailed(end.reason.orEmpty()))
        if (end !is TorState.On) throw DojoException(Problem.TorOff)
    }

    override fun http(address: String): SorobanHttp {
        val relay = SorobanRelay(requireNotNull(SorobanRelay.address(address)), client)
        return SorobanHttp(relay::post)
    }

    override fun bitcoin(dojo: String) = DojoBitcoin(Dojo((Pairing.read(dojo) as Pairing.Valid).pairing, client))

    override fun servers() = channelFlow {
        connect()
        val directory = DojoBay(client)
        val list = try {
            directory.list()
        } finally {
            directory.close()
        }
        coroutineScope {
            for (listing in list.testnet.filter { it.isUp }) launch {
                val dojo = Dojo(listing.pairing, client)
                try {
                    val soroban = dojo.connect().soroban
                    val findsCoins = async { dojo.findsCoins() }
                    val relay = soroban?.takeIf { answers(it) }
                    send(Server(listing.name ?: "Unnamed", listing.pairing.export(), relay?.let(SorobanRelay::text), findsCoins.await()))
                } catch (_: DojoException) {
                    // One that doesn't work isn't offered.
                } finally {
                    dojo.close()
                }
            }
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
