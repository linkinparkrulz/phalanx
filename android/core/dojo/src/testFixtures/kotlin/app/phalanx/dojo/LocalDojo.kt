package app.phalanx.dojo

import io.matthewnelson.kmp.tor.common.api.GeoipFiles
import io.matthewnelson.kmp.tor.common.api.ResourceLoader
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import java.io.File
import kotlin.time.Duration.Companion.seconds

/** The real Dojo, Soroban and Bitcoin that infrastructure/dojo-test/start.sh started, with DOJO_TEST set to its folder. */
class LocalDojo {
    private val folder = File(System.getenv("DOJO_TEST"))

    /** Its Bitcoin is a network of its own, with the same addresses as testnet. */
    private val chain = Chain("the test's own", ctl("bitcoin", "getblockhash", "0"))
    val tor = Tor(File.createTempFile("tor", "").apply { delete(); mkdirs() }, PrivateTor::create)

    fun hostname(service: String) = File(folder, "onions/$service/hostname").readText().trim()

    fun dojo(key: String = "testkey1"): Dojo {
        val text = """{"pairing":{"type":"dojo.api","version":"1.30.0","apikey":"$key","url":"http://${hostname("dojo")}/test/v2"}}"""
        return Dojo((Pairing.read(text) as Pairing.Valid).pairing, chain, tor::socks)
    }

    suspend fun start() {
        tor.start()
        val end = withTimeout(60.seconds) { tor.state.first { it is TorState.On || it is TorState.Stuck } }
        check(end is TorState.On) { "$end" }
    }

    fun stop() = tor.stop()

    /** Runs infrastructure/dojo-test/ctl.sh. */
    fun ctl(vararg command: String): String {
        val process = ProcessBuilder(File(folder, "ctl").path, *command).redirectErrorStream(true).start()
        val output = process.inputStream.bufferedReader().readText().trim()
        check(process.waitFor() == 0) { output }
        return output
    }

    companion object {
        val isThere get() = !System.getenv("DOJO_TEST").isNullOrEmpty()
    }
}

/** This computer's Tor program, started by start.sh's script, which keeps it off the real Tor network. */
private class PrivateTor : ResourceLoader.Tor.Exec() {
    companion object {
        fun create(folder: File): ResourceLoader.Tor = getOrCreate(
            folder,
            {
                it.mkdirs()
                GeoipFiles(File(it, "geoip").apply { writeText("") }, File(it, "geoip6").apply { writeText("") })
            },
            { File(System.getenv("DOJO_TEST"), "bin/app-tor") },
            {},
            { "PrivateTor" },
        )
    }
}
