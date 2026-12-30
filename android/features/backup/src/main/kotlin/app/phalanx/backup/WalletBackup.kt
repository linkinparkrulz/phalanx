package app.phalanx.backup

import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.ParticipantId
import app.phalanx.collaboration.RestoredWallet
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.Snapshot
import app.phalanx.collaboration.WalletTerms
import app.phalanx.proposals.Reach
import app.phalanx.signer.BackupWords
import app.phalanx.signer.Network
import app.phalanx.signer.OpenVaults
import app.phalanx.signer.VaultException
import app.phalanx.signer.WalletRecord
import app.phalanx.signer.hash
import app.phalanx.signer.recordFromBytes
import app.phalanx.signer.recordToBytes
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.Base64

/**
 * What one member needs to come back to one shared wallet. It is secret: a threshold of members' words can spend everything.
 *
 * It never holds anything that signing uses up, such as nonces or a device key. A restored phone makes new ones.
 */
@Serializable
class WalletBackup(
    /** The wallet's public ID. Its messages can't be found without this. */
    @SerialName("id") val session: SessionId,
    val terms: WalletTerms,
    val shareNumber: Int,
    /** 25 words. */
    val words: String,
    /** The members and the wallet's public key material, in the signing library's own format and base64. */
    val record: String,
    /** Descriptors, so that other software can watch the wallet. */
    val receive: String,
    val change: String,
    val nextReceive: Int = 0,
    val nextChange: Int = 0,
) {
    val reach get() = Reach(nextReceive.coerceAtLeast(0).toUInt(), nextChange.coerceAtLeast(0).toUInt())

    override fun toString() = "WalletBackup"
}

/** Whom a backup knows by which phone. Once this changes, a new backup saves its owner from accepting that phone again. */
fun CollaborationSession.phones(): String = others.joinToString { devices[it].orEmpty() }

/** Reads and restores shares through the signing library. */
class WalletBackups(private val vaults: OpenVaults) {
    suspend fun make(session: CollaborationSession, reach: Reach): WalletBackup = vaults.exclusive {
        try {
            val vault = vaults.open(session.id.value)
            val words = vault.backupWords()
            val descriptors = vault.descriptors()
            WalletBackup(
                session.id, session.terms, words.shareNumber.toInt(), words.words.joinToString(" "),
                Base64.getEncoder().encodeToString(recordToBytes(vault.walletRecord())), descriptors.receive, descriptors.change,
                reach.receive.toInt(), reach.change.toInt(),
            )
        } catch (e: VaultException) {
            throw BackupProblem("${session.terms.walletName} can't be backed up now: ${e.message}. Close the app, open it and try again.")
        }
    }

    /**
     * Brings back every wallet in [wallets] or none, for [self]. Only for an app that has no wallets yet. The others have to
     * accept this phone before it can approve payments, and the result asks them to.
     */
    suspend fun restore(wallets: List<WalletBackup>, self: ParticipantId, network: String, now: Long): Snapshot = vaults.exclusive {
        val made = mutableListOf<String>()
        try {
            val restored = wallets.map { wallet ->
                val terms = wallet.terms
                val name = wallet.session.value
                val record = read(wallet)
                val isSound = SHAPE.matches(name) && name !in made && terms.problem() == null && terms.network == network &&
                    record.plan.network == Network.TESTNET4 && record.plan.threshold.toInt() == terms.threshold &&
                    record.plan.members.map { it.contact } == terms.participants.map { it.value }
                val place = terms.participants.indexOf(self)
                if (!isSound || place < 0 || record.shareNumbers[place].toInt() != wallet.shareNumber) throw damaged(wallet)
                // From an attempt that was cut short, before anything could use it.
                if (name in vaults.names()) vaults.delete(name)
                made += name
                val vault = vaults.create(name)
                vault.restore(record, BackupWords(wallet.shareNumber.toUInt(), wallet.words.split(" ")))
                val descriptors = vault.descriptors()
                if (descriptors.receive != wallet.receive || descriptors.change != wallet.change) throw damaged(wallet)
                val devices = record.plan.members.associate { ParticipantId(it.contact) to it.device } + (self to vault.status().device)
                RestoredWallet(wallet.session, terms, devices, descriptors.hash())
            }
            Snapshot.restored(restored, self, now)
        } catch (e: Exception) {
            for (name in made) if (name in vaults.names()) vaults.delete(name)
            throw if (e is VaultException) BackupProblem("A wallet in this backup can't be restored: ${e.message}.") else e
        }
    }

    private fun read(wallet: WalletBackup): WalletRecord = try {
        recordFromBytes(Base64.getDecoder().decode(wallet.record))
    } catch (_: IllegalArgumentException) {
        throw damaged(wallet)
    }

    private fun damaged(wallet: WalletBackup) = BackupProblem("The details of ${wallet.terms.walletName} in this backup don't fit together, so nothing was restored.")

    private companion object {
        val SHAPE = Regex("[0-9a-f]{64}")
    }
}
