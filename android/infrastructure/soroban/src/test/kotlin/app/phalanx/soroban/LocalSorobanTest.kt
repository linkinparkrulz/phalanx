package app.phalanx.soroban

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationRepository
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.Snapshot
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
            process = ProcessBuilder(java, "-cp", System.getProperty("java.class.path"), "app.phalanx.soroban.LocalSorobanTestKt", url, folder.path, entropy, *task)
                .redirectErrorStream(true).start()
            val output = process.inputStream.bufferedReader()
            thread(isDaemon = true) { runCatching { output.forEachLine { lines += it } } }
        }

        /** As if the phone's battery died. */
        fun kill() = process.destroyForcibly().waitFor()

        fun awaitLine(text: String) {
            val end = System.nanoTime() + 60_000_000_000
            while (lines.none { it == text }) {
                assertTrue("No '$text' in $lines", System.nanoTime() < end)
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

    @Test fun `three programs agree, although one is killed and another comes late`() {
        val (alice, bob, charlie) = people
        bob.start("accept")
        alice.start("invite", bob.code, charlie.code)
        bob.awaitLine("AWAITING_PARTICIPANTS 2 of 3")
        alice.awaitLine("AWAITING_PARTICIPANTS 2 of 3")
        bob.kill()
        charlie.start("accept")
        alice.awaitLine("IN_PROGRESS 3 of 3")
        bob.start("wait")
        people.forEach { it.awaitLine("COMPLETED 3 of 3") }
    }

    @Test fun `declining reaches everyone`() {
        val (alice, bob, charlie) = people
        bob.start("accept")
        charlie.start("decline")
        alice.start("invite", bob.code, charlie.code)
        people.forEach { person ->
            val end = System.nanoTime() + 60_000_000_000
            while (person.lines.none { it.startsWith("DECLINED") }) {
                assertTrue("${person.lines}", System.nanoTime() < end)
                Thread.sleep(50)
            }
        }
        assertEquals(0, people.sumOf { person -> person.lines.count { it.startsWith("COMPLETED") } })
    }
}

private class FileRepository(private val file: File) : CollaborationRepository {
    override suspend fun load() = if (file.exists()) Json.decodeFromString(Snapshot.serializer(), file.readText()) else Snapshot()

    override suspend fun save(snapshot: Snapshot) {
        val new = File(file.path + ".new").apply { writeText(Json.encodeToString(Snapshot.serializer(), snapshot)) }
        Files.move(new.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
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
    val transport = AshigaruSorobanTransport(identity, http, SorobanConfiguration("testnet4", pollEvery = 1.seconds))
    val manager = CollaborationManager(identity.id, "testnet4", transport, FileRepository(File(folder, "sessions")))
    launch(Dispatchers.Default) { manager.run() }
    if (task == "invite") manager.invite("Family Vault", 2, args.drop(4).map(::ParticipantId))
    manager.sessions.collect { sessions ->
        for (session in sessions) {
            println("${session.state} ${session.accepted.size} of ${session.terms.participants.size}")
            if (session.state == CollaborationState.AWAITING_REVIEW && task == "accept") manager.accept(session.id)
            if (session.state == CollaborationState.AWAITING_REVIEW && task == "decline") manager.decline(session.id)
        }
    }
}
