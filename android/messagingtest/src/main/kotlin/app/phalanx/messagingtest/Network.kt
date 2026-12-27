package app.phalanx.messagingtest

import app.phalanx.dojo.Dojo
import app.phalanx.dojo.DojoBay
import app.phalanx.dojo.DojoException
import app.phalanx.dojo.Problem
import app.phalanx.dojo.Soroban
import app.phalanx.dojo.SorobanAddress
import app.phalanx.dojo.SorobanRelay
import app.phalanx.dojo.Tor
import app.phalanx.dojo.TorState
import app.phalanx.soroban.SorobanHttp
import kotlinx.coroutines.channels.ProducerScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/** A testnet Dojo's Soroban that its owner shares. */
data class Offer(val name: String, val address: String)

/** The way to the relays. Tests put something else in its place. */
interface Network {
    val tor: StateFlow<TorState>

    /** Returns once Tor is connected, and otherwise throws. */
    suspend fun connect()

    /** To the relay at [address], which [SorobanRelay] has read before. */
    fun http(address: String): SorobanHttp

    /** Asks the testnet Dojos on Dojo Bay for their Sorobans, and passes on each that answers. */
    fun offers(): Flow<Offer>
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

    override fun offers() = channelFlow {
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
                    dojo.connect().soroban?.let { offer(listing.name ?: "Unnamed", it) }
                } catch (_: DojoException) {
                    // One that doesn't work isn't offered.
                } finally {
                    dojo.close()
                }
            }
        }
    }

    private suspend fun ProducerScope<Offer>.offer(name: String, address: SorobanAddress) {
        val soroban = Soroban(address, client)
        try {
            soroban.check()
            send(Offer(name, SorobanRelay.text(address)))
        } finally {
            soroban.close()
        }
    }
}
