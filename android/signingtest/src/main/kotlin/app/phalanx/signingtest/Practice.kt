package app.phalanx.signingtest

import app.phalanx.signer.Answer
import app.phalanx.signer.BackupWords
import app.phalanx.signer.Chain
import app.phalanx.signer.Coin
import app.phalanx.signer.Member
import app.phalanx.signer.Network
import app.phalanx.signer.Payment
import app.phalanx.signer.Proposal
import app.phalanx.signer.Stage
import app.phalanx.signer.Vault
import app.phalanx.signer.VaultException
import app.phalanx.signer.VaultStore
import app.phalanx.signer.newPlan
import java.io.File
import java.security.SecureRandom

/** What one member's vault says. [generation] goes up each time it signs. */
data class MemberView(val name: String, val stage: Stage, val generation: Long)

data class Wallet(
    val threshold: Int,
    val members: List<MemberView>,
    /** Known once the wallet is ready. */
    val address: String?,
    val descriptor: String?,
    /** The made-up payment, as each signer sees it. */
    val payment: PaymentView?,
)

/** [proposal] is the proposer's copy. [approved] lists the members who signed on their own vault. */
data class PaymentView(val proposal: Proposal, val approved: Set<String>)

/** What each phone showed as the code for the new one, and whether the new one has the same wallet. */
data class ReplacementResult(val member: String, val codes: Set<String>, val isSameWallet: Boolean)

/** Whether an old copy of one member's files was turned away, and the real files still work. */
data class OldCopyResult(val member: String, val wasRefused: Boolean, val stillWorks: Boolean)

/**
 * A wallet whose members all live on this phone. Each has a separate vault with its own key and
 * database, and they only share the letters carried between them here. In the real app each vault is
 * on its owner's phone, and the letters go over the internet.
 *
 * One thread at a time.
 */
class Practice(private val store: VaultStore) {
    private val vaults = linkedMapOf<String, Vault>()

    /** Opens what an earlier run left. False if there is nothing. */
    fun load(): Boolean {
        close()
        // The names sort in the order the members joined.
        store.names().forEach { vaults[it] = store.open(it) }
        deliver()
        return vaults.isNotEmpty()
    }

    fun close() {
        vaults.values.forEach(Vault::close)
        vaults.clear()
    }

    fun create(threshold: Int, count: Int) = start(threshold, NAMES.take(count), isRecovery = false)

    private fun start(threshold: Int, names: List<String>, isRecovery: Boolean) {
        check(vaults.isEmpty() && store.names().isEmpty())
        names.forEach { vaults[it] = store.create(it) }
        val members = vaults.map { (name, vault) -> Member(name, vault.status().device) }
        val plan = newPlan(Network.TESTNET4, "Practice", threshold.toUShort(), members, isRecovery)
        vaults.values.forEach { it.join(plan) }
        deliver()
    }

    /** In the real app each owner does this alone, after reading the code to the others. */
    fun confirmCodes() {
        vaults.values.forEach(Vault::confirmCode)
        deliver()
    }

    fun view(): Wallet {
        val statuses = vaults.mapValues { it.value.status() }
        val isReady = statuses.values.all { it.stage == Stage.Ready }
        val first = vaults.values.first()
        return Wallet(
            threshold = statuses.values.first().plan?.threshold?.toInt() ?: 0,
            members = statuses.map { (name, s) -> MemberView(name, s.stage, s.generation.toLong()) },
            address = if (isReady) first.address(Chain.RECEIVE, 0u) else null,
            descriptor = if (isReady) first.descriptors().receive else null,
            payment = if (isReady) payment() else null,
        )
    }

    private fun payment(): PaymentView? {
        val proposal = vaults.firstNotNullOfOrNull { (name, vault) -> vault.proposals().lastOrNull { it.proposer == name } }
            ?: return null
        val approved = proposal.signers.filter { name ->
            vaults.getValue(name).proposals().any { it.id == proposal.id && it.myAnswer == Answer.APPROVED }
        }
        return PaymentView(proposal, approved.toSet())
    }

    /** Spends a coin that doesn't exist, so the result is a real signature that no network accepts. */
    fun propose(signers: List<String>) {
        clearPayments()
        val id = ByteArray(32).also(SecureRandom()::nextBytes).joinToString("") { "%02x".format(it) }
        val proposer = vaults.getValue(signers.first())
        proposer.propose(
            Payment(
                coins = listOf(Coin(id, 0u, 100_000u, Chain.RECEIVE, 0u)),
                to = proposer.address(Chain.RECEIVE, 1u),
                sats = 60_000u,
                feeRate = 2u,
                changeIndex = 0u,
                signers = signers,
            ),
        )
        deliver()
    }

    fun approve(member: String, id: String) {
        vaults.getValue(member).approve(id)
        deliver()
    }

    fun refuse(member: String, id: String) {
        vaults.getValue(member).refuse(id)
        deliver()
    }

    fun clearPayments() {
        for (vault in vaults.values) {
            for (proposal in vault.proposals()) {
                if (vault === vaults[proposal.proposer] && proposal.signedTx == null) vault.cancel(proposal.id)
            }
        }
        deliver()
        for (vault in vaults.values) vault.proposals().forEach { vault.forget(it.id) }
        deliver()
    }

    fun words(member: String): BackupWords = vaults.getValue(member).backupWords()

    /** Deletes every vault, then rebuilds the wallet from the words of [members] alone. */
    fun recover(members: List<String>) {
        val threshold = view().threshold
        val words = members.associateWith(::words)
        delete()
        start(threshold, members, isRecovery = true)
        words.forEach { (name, theirs) -> vaults.getValue(name).enterWords(theirs) }
        deliver()
    }

    /**
     * Deletes one member's vault and restores it from that member's backup alone. The others keep
     * theirs, and only accept the new phone.
     */
    fun replacePhone(member: String): ReplacementResult {
        clearPayments()
        val lost = vaults.getValue(member)
        val (record, words, before) = Triple(lost.walletRecord(), lost.backupWords(), lost.descriptors())
        lost.close()
        store.delete(member)
        val new = store.create(member)
        vaults[member] = new
        new.restore(record, words)

        val device = new.status().device
        // In the real app the member reads this code to each of the others.
        val codes = vaults.values.map { it.phoneCode(member, device) }.toSet()
        if (codes.size == 1) (vaults - member).values.forEach { it.replacePhone(member, device) }
        deliver()
        return ReplacementResult(member, codes, new.status().stage == Stage.Ready && new.descriptors() == before)
    }

    /**
     * Copies a member's files, lets that member sign, and puts the copy back, as a backup app would.
     * If the copy opened, it could sign again with the same nonces and give away the key share.
     */
    fun tryOldCopy(scratch: File): OldCopyResult {
        val member = vaults.keys.first()
        val signers = vaults.keys.take(view().threshold)
        val place = store.place(member)
        val copy = File(scratch, "old-copy")
        val current = File(scratch, "current")
        scratch.deleteRecursively()
        check(scratch.mkdirs())
        try {
            // Closed first, so the copy is complete.
            reopen(member) { check(place.copyRecursively(copy)) }
            propose(signers)
            val id = checkNotNull(payment()).proposal.id
            signers.forEach { approve(it, id) }

            var wasRefused = false
            reopen(member) {
                check(place.renameTo(current))
                try {
                    check(copy.copyRecursively(place))
                    wasRefused = try {
                        store.open(member).close()
                        false
                    } catch (_: VaultException.OldCopy) {
                        true
                    }
                } finally {
                    check(place.deleteRecursively() && current.renameTo(place))
                }
            }
            propose(signers)
            val next = checkNotNull(payment()).proposal.id
            signers.forEach { approve(it, next) }
            return OldCopyResult(member, wasRefused, stillWorks = payment()?.proposal?.signedTx != null)
        } finally {
            scratch.deleteRecursively()
        }
    }

    private fun reopen(member: String, action: () -> Unit) {
        vaults.getValue(member).close()
        try {
            action()
        } finally {
            vaults[member] = store.open(member)
        }
    }

    fun delete() {
        close()
        store.names().forEach(store::delete)
    }

    /** Carries letters until nobody has anything left to say. */
    private fun deliver() {
        repeat(MAX_ROUNDS) {
            var isQuiet = true
            for ((from, sender) in vaults) {
                for ((to, receiver) in vaults) {
                    if (from == to || sender.status().stage == Stage.NoPlan) continue
                    val letter = sender.letterFor(to) ?: continue
                    isQuiet = false
                    receiver.receive(from, letter.bytes)
                }
            }
            if (isQuiet) return
        }
        error("the vaults never stopped talking")
    }

    companion object {
        /** In alphabetical order, which [load] relies on. */
        val NAMES = listOf("alice", "bob", "carol", "dave", "erin")
        private const val MAX_ROUNDS = 100
    }
}
