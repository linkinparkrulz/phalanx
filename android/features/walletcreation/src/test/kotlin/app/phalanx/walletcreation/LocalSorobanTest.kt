package app.phalanx.walletcreation

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationRepository
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.Snapshot
import app.phalanx.signer.OpenVaults
import app.phalanx.signer.SealKeys
import app.phalanx.signer.VaultStore
import app.phalanx.soroban.AshigaruSorobanTransport
import app.phalanx.soroban.PayNymIdentity
import app.phalanx.soroban.SorobanConfiguration
import app.phalanx.soroban.SorobanHttp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.SecureRandom
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

/**
 * Three separate programs, each with its own payment code and storage, and a real Soroban server between them. It runs
 * only with SOROBAN_TEST set to that server's address: see infrastructure/soroban-test/test.sh.
 */
class LocalSorobanTest {
    private val url = System.getenv("SOROBAN_TEST").orEmpty()
    private val folder = Files.createTempDirectory("people").toFile()
    private val people = mutableListOf<Person>()

    private class Person(val entropy: String, val folder: File, val url: String) {
        val code = PayNymIdentity(entropy.hexToByteArray()).id.value
        val lines = CopyOnWriteArrayList<String>()
        private lateinit var process: Process

        fun start(vararg task: String) {
            val java = File(System.getProperty("java.home"), "bin/java").path
            process = ProcessBuilder(java, "-Djna.library.path=${System.getProperty("jna.library.path")}", "-cp", System.getProperty("java.class.path"), "app.phalanx.walletcreation.LocalSorobanTestKt", url, folder.path, entropy, *task)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader()
            thread(isDaemon = true) { runCatching { output.forEachLine { lines += it } } }
        }

        /** As if the phone's battery died. */
        fun kill() {
            process.destroyForcibly().waitFor()
        }

        fun awaitLine(start: String): String {
            val end = System.nanoTime() + 90_000_000_000
            while (true) {
                lines.find { it.startsWith(start) }?.let { return it }
                assertTrue("No '$start' in $lines", System.nanoTime() < end)
                Thread.sleep(50)
            }
        }
    }

    @Before fun start() {
        assumeTrue("Needs a local Soroban", url.isNotEmpty())
        repeat(3) { number ->
            val entropy = ByteArray(32).also(SecureRandom()::nextBytes).toHexString()
            people += Person(entropy, File(folder, "$number").apply { mkdirs() }, url)
        }
    }

    @After fun stop() {
        people.forEach { runCatching { it.kill() } }
        folder.deleteRecursively()
    }

    @Test fun `three programs make the same wallet, although one is killed and another comes late`() {
        val (alice, bob, charlie) = people
        bob.start("accept")
        alice.start("invite", bob.code, charlie.code)
        bob.awaitLine("AWAITING_PARTICIPANTS 2 of 3")
        alice.awaitLine("AWAITING_PARTICIPANTS 2 of 3")
        bob.kill()
        charlie.start("accept")
        alice.awaitLine("IN_PROGRESS 3 of 3")
        bob.start("wait")
        assertEquals(1, people.map { it.awaitLine("CODE ") }.toSet().size)
        val wallets = people.map { it.awaitLine("ADDRESS ") }
        println(wallets)
        assertEquals(1, wallets.toSet().size)
    }

    @Test fun `declining reaches everyone`() {
        val (alice, bob, charlie) = people
        bob.start("accept")
        charlie.start("decline")
        alice.start("invite", bob.code, charlie.code)
        people.forEach { it.awaitLine("DECLINED ") }
        assertEquals(0, people.sumOf { person -> person.lines.count { it.startsWith("IN_PROGRESS") } })
    }
}

private class FileRepository(private val file: File) : CollaborationRepository {
    override suspend fun load() = if (file.exists()) Json.decodeFromString(Snapshot.serializer(), file.readText()) else Snapshot()

    override suspend fun save(snapshot: Snapshot) {
        val new = File(file.path + ".new").apply { writeText(Json.encodeToString(Snapshot.serializer(), snapshot)) }
        Files.move(new.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Stands in for the Keystore, and unlike it keeps the keys in files, so that a program can be started again. */
private class FileKeys(private val folder: File) : SealKeys {
    init {
        folder.mkdirs()
    }

    override fun create(name: String) = ByteArray(32).also(SecureRandom()::nextBytes).let {
        File(folder, name).writeBytes(it)
        SecretKeySpec(it, "AES")
    }

    override fun find(name: String) = File(folder, name).takeIf { it.exists() }?.let { SecretKeySpec(it.readBytes(), "AES") }
    override fun names() = folder.list().orEmpty().toSet()
    override fun destroy(name: String) {
        File(folder, name).delete()
    }
}

/** One person's phone: address, folder, entropy, and then "accept", "decline", "wait" or "invite" with two payment codes. */
fun main(args: Array<String>): Unit = runBlocking {
    val (url, folder, entropy, task) = args
    val client = HttpClient.newBuilder().proxy(HttpClient.Builder.NO_PROXY).build()
    val http = SorobanHttp { json ->
        val request = HttpRequest.newBuilder(URI("$url/rpc")).header("content-type", "application/json")
        client.send(request.POST(HttpRequest.BodyPublishers.ofString(json)).build(), HttpResponse.BodyHandlers.ofString()).body()
    }
    val identity = PayNymIdentity(entropy.hexToByteArray())
    val transport = AshigaruSorobanTransport(identity, { http }, SorobanConfiguration("testnet4", pollEvery = 1.seconds)).apply { lookAt(listOf(url)) }
    val manager = CollaborationManager(identity.id, "testnet4", transport, FileRepository(File(folder, "sessions")))
    val creator = WalletCreator(manager, OpenVaults(VaultStore(File(folder, "vaults"), FileKeys(File(folder, "keys")))))
    launch(Dispatchers.Default) { manager.run() }
    launch(Dispatchers.Default) { creator.run() }
    launch {
        creator.wallets.collect { wallets ->
            for ((id, progress) in wallets) {
                if (progress is WalletProgress.CompareCode && progress.everyoneMatches) {
                    println("CODE ${progress.code}")
                    creator.confirmCode(id, progress.code)
                }
                if (progress is WalletProgress.Made) println("ADDRESS ${progress.address}")
            }
        }
    }
    if (task == "invite") manager.invite("Family Vault", 2, args.drop(4).map(::ParticipantId))
    manager.sessions.collect { sessions ->
        for (session in sessions) {
            println("${session.state} ${session.accepted.size} of ${session.terms.participants.size}")
            if (session.state == CollaborationState.AWAITING_REVIEW && task == "accept") manager.accept(session.id)
            if (session.state == CollaborationState.AWAITING_REVIEW && task == "decline") manager.decline(session.id)
        }
    }
}
