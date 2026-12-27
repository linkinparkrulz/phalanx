package app.phalanx.model

/** How many members must take part to spend, out of how many hold a share. */
data class Threshold(val required: Int, val total: Int) {
    init {
        require(required in 1..total)
    }

    val label get() = "$required-of-$total"

    companion object {
        val supported = listOf(Threshold(2, 2), Threshold(2, 3), Threshold(3, 5))
    }
}

enum class MemberState { Ready, Waiting, Offline, Declined }

data class Member(
    val id: String,
    val name: String,
    val state: MemberState,
) {
    val isYou get() = id == YOU

    companion object {
        const val YOU = "you"
    }
}

data class Coin(
    val id: String,
    val address: String,
    val amount: Sats,
    val confirmations: Int,
    val label: String,
    val isChange: Boolean = false,
    /** A local preference. Other participants can still propose spending this coin. */
    val isFrozen: Boolean = false,
) {
    val isConfirmed get() = confirmations > 0
}

data class TxPart(
    val address: String,
    val amount: Sats,
    val isOwned: Boolean,
    val isChange: Boolean = false,
)

data class Transaction(
    val id: String,
    val label: String,
    val timestamp: Long,
    val inputs: List<TxPart>,
    val outputs: List<TxPart>,
    val feeRate: Long,
    val vsize: Long,
    val confirmations: Int,
    val blockHeight: Int?,
    val proposalId: String? = null,
) {
    /** The change this transaction makes to the wallet balance, miner fee included. */
    val net: Sats =
        outputs.filter { it.isOwned }.map { it.amount }.total() -
            inputs.filter { it.isOwned }.map { it.amount }.total()
    val fee: Sats = inputs.map { it.amount }.total() - outputs.map { it.amount }.total()
    val isIncoming get() = net > Sats.Zero
    val isConfirmed get() = confirmations > 0
}

enum class WalletStage {
    /** Waiting for every invited member to accept. */
    Inviting,

    /** Everyone accepted. The members still have to agree on one configuration. */
    Agreeing,

    /** Setup finished, but no backup holds this member's share yet. */
    NeedsBackup,
    Ready,
}

/** One account in the list: personal, or shared with other people. */
data class Wallet(
    val id: String,
    val name: String,
    val network: BitcoinNetwork,
    val stage: WalletStage,
    /** Which personal account this is. Null for a shared one. */
    val personal: PersonalAccount? = null,
    /** Only shared accounts have a threshold and members worth showing. */
    val threshold: Threshold = Threshold(1, 1),
    val members: List<Member> = emptyList(),
    val coins: List<Coin> = emptyList(),
    val transactions: List<Transaction> = emptyList(),
    val receiveIndex: Int = 0,
    val createdAt: Long,
) {
    val isPersonal get() = personal != null
    val isSpendable get() = personal?.isSpendable != false
    val script get() = personal?.script ?: ScriptType.Taproot
    val confirmed get() = coins.filter { it.isConfirmed }.map { it.amount }.total()
    val pending get() = coins.filterNot { it.isConfirmed }.map { it.amount }.total()
    /** Personal accounts share the fingerprint of the words and passphrase behind them. */
    val fingerprint get() = DemoText.hex("fingerprint-${if (isPersonal) "personal" else id}", 8)
    val receiveAddress get() = DemoText.address("$id-receive-$receiveIndex", script)
    val canReceive get() = stage == WalletStage.Ready && isSpendable
    val hasDecline get() = members.any { it.state == MemberState.Declined }
}

enum class MemberDecision { Waiting, Approved, Signed, Rejected }

enum class ProposalStage(val isOpen: Boolean) {
    AwaitingApproval(true),
    CollectingSignatures(true),
    Finalized(true),
    Broadcast(false),
    Confirmed(false),
    Rejected(false),
    Cancelled(false),
    Expired(false),
}

data class Proposal(
    val id: String,
    val walletId: String,
    val initiatorId: String,
    val label: String,
    val recipient: String,
    val plan: SpendPlan,
    val createdAt: Long,
    val expiresAt: Long,
    val decisions: Map<String, MemberDecision>,
    val stage: ProposalStage,
    val transactionId: String? = null,
) {
    val approvals
        get() = decisions.values.count { it == MemberDecision.Approved || it == MemberDecision.Signed }
    val signatures get() = decisions.values.count { it == MemberDecision.Signed }
    val needsYou
        get() = stage == ProposalStage.AwaitingApproval &&
            decisions[Member.YOU] == MemberDecision.Waiting
}

data class Contact(
    val id: String,
    val name: String,
    val isVerified: Boolean,
    val youFollow: Boolean,
    val followsYou: Boolean,
) {
    val paymentCode get() = DemoText.paymentCode(id)
}

data class Invitation(
    val id: String,
    val walletName: String,
    val network: BitcoinNetwork,
    val fromId: String,
    val threshold: Threshold,
    val memberIds: List<String>,
    val receivedAt: Long,
)

/** The PayNym. It comes from the personal wallet and belongs to the person, not to a shared account. */
data class Identity(val name: String) {
    val paymentCode get() = DemoText.paymentCode("identity-$name")
}

enum class Backend(val title: String, val detail: String) {
    DojoBay("Dojo Bay", "A Dojo run by someone in the community"),
    PersonalDojo("Personal Dojo", "A Dojo that you run yourself"),
}

data class NetworkState(
    val isOnline: Boolean,
    val backend: Backend,
    /** The network being looked at. Only its wallets, invitations and activity are shown. */
    val bitcoin: BitcoinNetwork,
    val blockHeights: Map<BitcoinNetwork, Int>,
    val lastSync: Long,
) {
    val blockHeight get() = blockHeights.getValue(bitcoin)
}

data class Settings(
    val hideBalances: Boolean = false,
    val denomination: Denomination = Denomination.Btc,
    val appLock: Boolean = true,
    val blockScreenshots: Boolean = false,
)

data class DemoState(
    /** Whether the welcome screen is behind us. */
    val isSetUp: Boolean = false,
    /** Null until a PayNym is claimed. */
    val identity: Identity? = null,
    val wallets: List<Wallet> = emptyList(),
    val proposals: List<Proposal> = emptyList(),
    val contacts: List<Contact> = emptyList(),
    val invitations: List<Invitation> = emptyList(),
    /** Null until the first one is made. */
    val backup: Backup? = null,
    val network: NetworkState,
    val settings: Settings = Settings(),
    /** Source of ids for things created during the demo. */
    val sequence: Int = 1,
) {
    val visibleWallets get() = wallets.filter { it.network == network.bitcoin }
    val personalAccounts get() = visibleWallets.filter { it.isPersonal }
    val sharedAccounts get() = visibleWallets.filterNot { it.isPersonal }

    /** What you can spend alone. Shared accounts are never part of it. */
    val spendableAccounts get() = personalAccounts.filter { it.isSpendable }
    val hasPersonalWallet get() = wallets.any { it.isPersonal }

    /** Shared accounts that would be lost with this phone. Recovery words can't bring them back. */
    val missingFromBackup
        get() = wallets.filter {
            !it.isPersonal && it.stage >= WalletStage.NeedsBackup && it.id !in backup?.covers.orEmpty()
        }
    val visibleInvitations get() = invitations.filter { it.network == network.bitcoin }

    fun wallet(id: String) = wallets.find { it.id == id }
    fun proposal(id: String) = proposals.find { it.id == id }
    fun contact(id: String) = contacts.find { it.id == id }
    fun proposalsFor(walletId: String) = proposals.filter { it.walletId == walletId }

    fun memberName(id: String): String =
        if (id == Member.YOU) "You" else contact(id)?.name ?: "Unknown participant"

    fun paymentCode(memberId: String): String =
        identity?.paymentCode.takeIf { memberId == Member.YOU } ?: DemoText.paymentCode(memberId)

    /** Coins held by an open proposal, mapped to that proposal. */
    fun reservations(walletId: String): Map<String, Proposal> =
        proposalsFor(walletId).filter { it.stage.isOpen }
            .flatMap { proposal -> proposal.plan.inputs.map { it.id to proposal } }
            .toMap()

    /** Coins a new proposal could use: confirmed, unreserved and not frozen here. */
    fun spendableCoins(walletId: String): List<Coin> {
        val reserved = reservations(walletId).keys
        return wallet(walletId)?.takeIf { it.isSpendable }?.coins.orEmpty()
            .filter { it.isConfirmed && !it.isFrozen && it.id !in reserved }
    }
}
