package app.phalanx.dojo

import io.matthewnelson.kmp.tor.common.api.ResourceLoader
import io.matthewnelson.kmp.tor.resource.noexec.tor.ResourceLoaderTorNoExec
import io.matthewnelson.kmp.tor.runtime.Action.Companion.startDaemonAsync
import io.matthewnelson.kmp.tor.runtime.Action.Companion.stopDaemonAsync
import io.matthewnelson.kmp.tor.runtime.RuntimeEvent
import io.matthewnelson.kmp.tor.runtime.TorRuntime
import io.matthewnelson.kmp.tor.runtime.core.OnEvent
import io.matthewnelson.kmp.tor.runtime.core.config.IntervalUnit
import io.matthewnelson.kmp.tor.runtime.core.config.TorOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.InetSocketAddress
import kotlin.time.Duration.Companion.seconds

sealed interface TorState {
    data object Off : TorState
    data class Starting(val percent: Int) : TorState
    data class On(internal val socks: InetSocketAddress) : TorState

    /** It made no progress at all, even after a fresh start. [reason] is Tor's own, if it gave one. */
    data class Stuck(val reason: String?) : TorState
}

/**
 * Tor, running inside this app. Adapted from Sentinel's SentinelTorManager (public domain). There may be only one for a
 * [folder], which holds what Tor remembers about its network.
 */
class Tor internal constructor(private val folder: File, private val program: (File) -> ResourceLoader.Tor) {
    // Deprecated on desktops only, where the tests bring their own.
    @Suppress("DEPRECATION")
    constructor(folder: File) : this(folder, ResourceLoaderTorNoExec::getOrCreate)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private var job: Job? = null

    private var isWanted = false
    private var percent = 0
    private var isDaemonOn = false
    private var socks: InetSocketAddress? = null

    private val current = MutableStateFlow<TorState>(TorState.Off)
    val state = current.asStateFlow()

    /** Tor's port on this device while it is connected. Without it nothing can be sent, by design. */
    internal fun socks(): InetSocketAddress? = (current.value as? TorState.On)?.socks

    private val runtime by lazy {
        val environment = TorRuntime.Environment.Builder(File(folder, "work"), File(folder, "cache"), program)
        TorRuntime.Builder(environment) {
            // The library throws errors that nobody listens for. [start] notices when Tor gets nowhere.
            observerStatic(RuntimeEvent.ERROR) {}
            observerStatic(RuntimeEvent.STATE, OnEvent.Executor.Immediate) { new ->
                update {
                    isDaemonOn = new.daemon.isOn
                    percent = new.daemon.bootstrap.toInt()
                }
            }
            observerStatic(RuntimeEvent.LISTENERS, OnEvent.Executor.Immediate) { listeners ->
                update { socks = listeners.socks.firstOrNull()?.let { InetSocketAddress(it.address.value, it.port.value) } }
            }
            config {
                TorOption.__SocksPort.configure { auto() }
                // Less traffic and battery use on a phone.
                TorOption.ConnectionPadding.configure { disable() }
                TorOption.ReducedConnectionPadding.configure(true)
                TorOption.DormantClientTimeout.configure(10, IntervalUnit.MINUTES)
                TorOption.DormantCanceledByStartup.configure(true)
            }
        }
    }

    @Synchronized
    private fun update(change: () -> Unit) {
        change()
        val port = socks
        current.value = when {
            !isWanted -> current.value as? TorState.Stuck ?: TorState.Off
            isDaemonOn && percent == 100 && port != null -> TorState.On(port)
            else -> TorState.Starting(percent)
        }
    }

    /** Connects in the background. [state] tells how far it is. */
    @Synchronized
    fun start() {
        if (isWanted) return
        update { isWanted = true }
        job = scope.launch {
            // Tor sometimes hangs before its first step. A restart helps, and if not, forgetting what it saved.
            var reason: String? = null
            for ((patience, forget) in listOf(15.seconds to false, 20.seconds to false, 35.seconds to true)) {
                val hasStarted = lock.withLock {
                    stopDaemon()
                    if (forget) folder.listFiles()?.forEach { it.deleteRecursively() }
                    try {
                        runtime.startDaemonAsync()
                        true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        reason = e.message
                        false
                    }
                }
                if (!hasStarted) continue
                val moved = withTimeoutOrNull(patience) { state.first { it is TorState.On || it is TorState.Starting && it.percent > 0 } }
                if (moved != null) return@launch
            }
            lock.withLock { stopDaemon() }
            update {
                isWanted = false
                current.value = TorState.Stuck(reason)
            }
        }
    }

    /** Disconnects. Whatever is still being sent fails. */
    fun stop() {
        synchronized(this) {
            job?.cancel()
            update {
                isWanted = false
                current.value = TorState.Off
            }
        }
        scope.launch {
            lock.withLock { if (synchronized(this@Tor) { !isWanted }) stopDaemon() }
        }
    }

    private suspend fun stopDaemon() {
        withTimeoutOrNull(15.seconds) {
            try {
                runtime.stopDaemonAsync()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // It wasn't running.
            }
        }
        update {
            isDaemonOn = false
            percent = 0
            socks = null
        }
    }
}
