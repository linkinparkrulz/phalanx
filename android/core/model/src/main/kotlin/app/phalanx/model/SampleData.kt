package app.phalanx.model

enum class Scenario(val title: String, val detail: String) {
    Standard("Sample wallets", "Three wallets, with one proposal waiting for you"),
    Busy("Many pending requests", "Several proposals and invitations at once"),
    Offline("No connection", "Sample wallets while Tor and the Dojo can't be reached"),
    Empty("New identity", "Your identity is set up, but you have no wallets"),
    Start("First launch", "Back to the welcome screen"),
}

object SampleData {
    private const val MINUTE = 60_000L
    private const val HOUR = 60 * MINUTE
    private const val DAY = 24 * HOUR
    private val heights = mapOf(BitcoinNetwork.Mainnet to 900_000, BitcoinNetwork.Testnet to 130_000)

    const val FAMILY = "family"
    const val BUSINESS = "business"
    const val JOINT = "joint"
    const val PRACTICE = "practice"
    const val FAMILY_PROPOSAL = "proposal-roof"

    val contacts = listOf(
        Contact("alice", "Alice", isVerified = true, youFollow = true, followsYou = true),
        Contact("bob", "Bob", isVerified = true, youFollow = true, followsYou = true),
        Contact("charlie", "Charlie", isVerified = true, youFollow = true, followsYou = true),
        Contact("dana", "Dana", isVerified = true, youFollow = true, followsYou = false),
        Contact("erin", "Erin Featherstonehaugh-Montgomery", isVerified = false, youFollow = true, followsYou = true),
    )

    fun load(scenario: Scenario, now: Long, settings: Settings = Settings(), bitcoin: BitcoinNetwork = BitcoinNetwork.Mainnet): DemoState {
        val network = NetworkState(
            isOnline = scenario != Scenario.Offline,
            backend = Backend.DojoBay,
            bitcoin = if (scenario == Scenario.Start) BitcoinNetwork.Mainnet else bitcoin,
            blockHeights = heights,
            lastSync = if (scenario == Scenario.Offline) now - 5 * HOUR else now - 2 * MINUTE,
        )
        if (scenario == Scenario.Start) return DemoState(network = network, settings = settings)
        val base = DemoState(
            identity = Identity("Satoshi's cousin", isBackupVerified = true),
            contacts = contacts,
            network = network,
            settings = settings,
        )
        if (scenario == Scenario.Empty) return base
        val sample = base.copy(wallets = listOf(family(now), business(now), joint(now), practice(now)))
        val withProposals = sample
            .propose(FAMILY_PROPOSAL, FAMILY, "bob", "Roof repair", 2_500_000, 6, now - 3 * HOUR, approvedBy = setOf("bob"))
            .propose("proposal-hosting", BUSINESS, Member.YOU, "Hosting invoice", 1_200_000, 4, now - 20 * HOUR, approvedBy = setOf(Member.YOU, "dana"))
            .propose("proposal-practice", PRACTICE, "alice", "Practice payment", 5_000_000, 2, now - 2 * HOUR, approvedBy = setOf("alice"))
            .propose("proposal-laptop", BUSINESS, "dana", "New laptop", 3_000_000, 4, now - 9 * DAY, stage = ProposalStage.Rejected)
            .copy(invitations = listOf(invitation("invite-club", "Climbing Club", "charlie", Threshold(2, 3), listOf("charlie", "alice"), now - DAY)))
        return if (scenario == Scenario.Busy) busy(withProposals, now) else withProposals
    }

    private fun busy(state: DemoState, now: Long) = state
        .propose("proposal-school", FAMILY, "alice", "School fees for the spring term, second instalment", 900_000, 9, now - HOUR, approvedBy = setOf("alice"))
        .propose("proposal-payroll", BUSINESS, "alice", "Payroll", 9_000_000, 12, now - 30 * MINUTE, approvedBy = setOf("alice", "bob"))
        .propose("proposal-dinner", JOINT, "alice", "Anniversary dinner", 150_000, 3, now - 10 * MINUTE, approvedBy = setOf("alice"))
        .copy(
            invitations = state.invitations +
                invitation("invite-estate", "Estate Reserve", "bob", Threshold(3, 5), listOf("bob", "alice", "charlie", "dana"), now - 2 * HOUR),
        )

    private fun family(now: Long) = wallet(
        FAMILY, "Family Savings", Threshold(2, 3), listOf("alice", "bob"), now - 200 * DAY, now - 12 * DAY,
        History(FAMILY, now).apply {
            receive("Opening deposit", 6_000_000, daysAgo = 190)
            receive("Tax refund", 2_400_000, daysAgo = 96)
            spend("Car service", 850_000, feeRate = 8, daysAgo = 41)
            receiveUpTo("Monthly savings", 12_840_000, daysAgo = 6)
        },
    )

    private fun business(now: Long) = wallet(
        BUSINESS, "Business Treasury", Threshold(3, 5), listOf("alice", "bob", "charlie", "dana"), now - 320 * DAY, now - 30 * DAY,
        History(BUSINESS, now).apply {
            receive("Founders' deposit", 20_000_000, daysAgo = 310)
            receive("Invoice 1041", 11_500_000, daysAgo = 72)
            spend("Conference stand", 4_100_000, feeRate = 11, daysAgo = 33)
            receiveUpTo("Invoice 1058", 45_210_000, daysAgo = 9)
            receive("Invoice 1063", 750_000, daysAgo = 0)
        },
    )

    private fun joint(now: Long) = wallet(
        JOINT, "Joint Account", Threshold(2, 2), listOf("alice"), now - 150 * DAY, now - 104 * DAY,
        History(JOINT, now).apply {
            receive("Shared costs", 1_500_000, daysAgo = 88)
            receiveUpTo("Holiday fund", 2_250_000, daysAgo = 17)
        },
    )

    private fun practice(now: Long) = wallet(
        PRACTICE, "Practice Wallet", Threshold(2, 3), listOf("alice", "bob"), now - 20 * DAY, now - 19 * DAY,
        History(PRACTICE, now, BitcoinNetwork.Testnet).apply {
            receive("Test coins", 80_000_000, daysAgo = 18)
            spend("First test payment", 10_000_000, feeRate = 1, daysAgo = 11)
            receiveUpTo("More test coins", 150_000_000, daysAgo = 4)
        },
    )

    private fun wallet(
        id: String, name: String, threshold: Threshold, others: List<String>,
        createdAt: Long, backupAt: Long, history: History,
    ) = Wallet(
        id = id,
        name = name,
        network = history.network,
        threshold = threshold,
        members = listOf(Member(Member.YOU, "You", MemberState.Ready)) + others.mapIndexed { index, other ->
            val state = if (index > 0 && index == others.lastIndex) MemberState.Offline else MemberState.Ready
            Member(other, contacts.first { it.id == other }.name, state)
        },
        stage = WalletStage.Ready,
        coins = history.coins.toList(),
        transactions = history.transactions.sortedByDescending { it.timestamp },
        backupVerifiedAt = backupAt,
        receiveIndex = 7,
        createdAt = createdAt,
    )

    private fun invitation(id: String, name: String, from: String, threshold: Threshold, members: List<String>, at: Long) =
        Invitation(id, name, BitcoinNetwork.Mainnet, from, threshold, members, at)

    private fun DemoState.propose(
        id: String, walletId: String, by: String, label: String, amount: Long, feeRate: Long, at: Long,
        approvedBy: Set<String> = emptySet(), stage: ProposalStage = ProposalStage.AwaitingApproval,
    ): DemoState {
        val members = checkNotNull(wallet(walletId)).members
        val result = SpendPlanner.plan(spendableCoins(walletId), Sats(amount), feeRate, useAll = false)
        val plan = (result as? PlanResult.Ready)?.plan ?: error("Sample proposal $id is not funded: $result")
        val proposal = Proposal(
            id = id, walletId = walletId, initiatorId = by, label = label,
            recipient = DemoText.address("recipient-$id"), plan = plan,
            createdAt = at, expiresAt = at + DemoEngine.PROPOSAL_LIFETIME_MILLIS,
            decisions = members.associate {
                it.id to when {
                    stage == ProposalStage.Rejected && it.id != by -> MemberDecision.Rejected
                    it.id in approvedBy -> MemberDecision.Approved
                    else -> MemberDecision.Waiting
                }
            },
            stage = stage,
        )
        return copy(proposals = (proposals + proposal).sortedByDescending { it.createdAt })
    }

    /** The transaction a finished proposal turns into. */
    internal fun spend(proposal: Proposal, now: Long): Transaction {
        val plan = proposal.plan
        return Transaction(
            id = DemoText.hex("tx-${proposal.id}-${proposal.createdAt}"),
            label = proposal.label,
            timestamp = now,
            inputs = plan.inputs.map { TxPart(it.address, it.amount, isOwned = true) },
            outputs = outputs(proposal.id, proposal.recipient, plan),
            feeRate = plan.feeRate,
            vsize = plan.vsize,
            confirmations = 0,
            blockHeight = null,
            proposalId = proposal.id,
        )
    }

    private fun outputs(seed: String, recipient: String, plan: SpendPlan) = buildList {
        add(TxPart(recipient, plan.amount, isOwned = false))
        if (plan.change > Sats.Zero) {
            add(TxPart(DemoText.address("change-$seed"), plan.change, isOwned = true, isChange = true))
        }
    }

    /** The coins a transaction leaves in this wallet. */
    internal fun ownedCoins(transaction: Transaction): List<Coin> =
        transaction.outputs.withIndex().filter { it.value.isOwned }.map { (index, output) ->
            Coin(
                id = "${transaction.id}:$index",
                address = output.address,
                amount = output.amount,
                confirmations = transaction.confirmations,
                label = transaction.label,
                isChange = output.isChange,
            )
        }

    /** Plays receipts and payments in order, so the coins and history always agree. */
    private class History(
        private val walletId: String,
        private val now: Long,
        val network: BitcoinNetwork = BitcoinNetwork.Mainnet,
    ) {
        var coins = listOf<Coin>()
            private set
        val transactions = mutableListOf<Transaction>()

        fun receiveUpTo(label: String, balance: Long, daysAgo: Int) =
            receive(label, balance - coins.map { it.amount }.total().value, daysAgo)

        fun receive(label: String, amount: Long, daysAgo: Int) {
            val seed = "$walletId-${transactions.size}"
            val size = SpendPlanner.vsize(1, 1)
            val fee = Sats(size * 5)
            add(
                transaction(
                    seed, label, daysAgo, 5, size,
                    inputs = listOf(TxPart(DemoText.address("sender-$seed"), Sats(amount) + fee, isOwned = false)),
                    outputs = listOf(TxPart(DemoText.address("$walletId-receive-${transactions.size}"), Sats(amount), isOwned = true)),
                ),
            )
        }

        fun spend(label: String, amount: Long, feeRate: Long, daysAgo: Int) {
            val seed = "$walletId-${transactions.size}"
            val plan = (SpendPlanner.plan(coins, Sats(amount), feeRate, useAll = false) as PlanResult.Ready).plan
            coins = coins - plan.inputs.toSet()
            add(
                transaction(
                    seed, label, daysAgo, feeRate, plan.vsize,
                    inputs = plan.inputs.map { TxPart(it.address, it.amount, isOwned = true) },
                    outputs = outputs(seed, DemoText.address("recipient-$seed"), plan),
                ),
            )
        }

        private fun transaction(
            seed: String, label: String, daysAgo: Int, feeRate: Long, vsize: Long,
            inputs: List<TxPart>, outputs: List<TxPart>,
        ): Transaction {
            val blocks = daysAgo * 144
            return Transaction(
                id = DemoText.hex("tx-$seed"),
                label = label,
                timestamp = if (daysAgo == 0) now - 25 * MINUTE else now - daysAgo * DAY,
                inputs = inputs,
                outputs = outputs,
                feeRate = feeRate,
                vsize = vsize,
                confirmations = blocks,
                blockHeight = if (blocks == 0) null else heights.getValue(network) - blocks + 1,
            )
        }

        private fun add(transaction: Transaction) {
            transactions += transaction
            coins = coins + ownedCoins(transaction)
        }
    }
}
