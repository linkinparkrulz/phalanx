package app.phalanx.proposals

import app.phalanx.collaboration.CollaborationManager
import app.phalanx.collaboration.CollaborationState
import app.phalanx.collaboration.InMemoryRelay
import app.phalanx.collaboration.InMemoryRepository
import app.phalanx.collaboration.InMemoryTransport
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.SessionId
import app.phalanx.signer.FakeKeys
import app.phalanx.signer.OpenVaults
import app.phalanx.signer.VaultStore
import app.phalanx.walletcreation.WalletCreator
import app.phalanx.walletcreation.WalletProgress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.file.Files
import kotlin.time.Duration.Companion.seconds

/** Phones with real vaults, which share nothing but a relay. */
class Phones : AutoCloseable {
    val relay = InMemoryRelay()
    private val folder = Files.createTempDirectory("phones").toFile()
    private val scope = CoroutineScope(Dispatchers.Default)

    override fun close() {
        scope.cancel()
        folder.deleteRecursively()
    }

    inner class Phone(name: String) {
        val id = ParticipantId(name)
        private val storage = InMemoryRepository()
        private val store = VaultStore(folder.resolve(name), FakeKeys())
        lateinit var manager: CollaborationManager
        lateinit var creator: WalletCreator
        lateinit var payments: SharedPayments
        lateinit var vaults: OpenVaults
        private var job: Job? = null

        init {
            on()
        }

        fun on() {
            manager = CollaborationManager(id, "testnet4", InMemoryTransport(id, relay), storage)
            vaults = OpenVaults(store)
            creator = WalletCreator(manager, vaults)
            payments = SharedPayments(manager, vaults)
            job = scope.launch {
                launch { manager.run() }
                launch { creator.run() }
                payments.run()
            }
        }

        suspend fun off() = job!!.cancelAndJoin()

        suspend fun until(id: SessionId, what: (SharedWallet) -> Boolean): SharedWallet =
            withTimeoutOrNull(60.seconds) { payments.wallets.first { all -> all[id]?.let(what) == true } }?.getValue(id)
                ?: throw AssertionError("${this.id.value} waited too long: ${payments.wallets.value[id]}")

        /** Waits until this phone's newest view of the payment is at [stage]. */
        suspend fun until(id: SessionId, proposal: String, stage: PaymentStage) =
            until(id) { wallet -> wallet.payments.any { it.proposal.id == proposal && it.stage == stage } }.payments.single { it.proposal.id == proposal }
    }

    /** Makes a real 2 of 3 wallet. */
    suspend fun make(): Triple<SessionId, List<Phone>, String> {
        val phones = listOf("alice", "bob", "charlie").map(::Phone)
        val id = phones.first().manager.invite("Family Vault", 2, phones.drop(1).map { it.id })
        for (phone in phones.drop(1)) {
            phone.manager.sessions.first { all -> all.any { it.state == CollaborationState.AWAITING_REVIEW } }
            phone.manager.accept(id)
        }
        val codes = phones.map { phone ->
            phone.creator.wallets.first { (it[id] as? WalletProgress.CompareCode)?.everyoneMatches == true }[id] as WalletProgress.CompareCode
        }
        phones.forEach { it.creator.confirmCode(id, codes.first().code) }
        val addresses = phones.map { phone -> (phone.creator.wallets.first { it[id] is WalletProgress.Made }[id] as WalletProgress.Made).address }
        phones.forEach { it.until(id) { true } }
        return Triple(id, phones, addresses.toSet().single())
    }
}
