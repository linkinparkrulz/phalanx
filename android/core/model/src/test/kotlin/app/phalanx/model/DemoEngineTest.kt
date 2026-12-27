package app.phalanx.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoEngineTest {
    private val now = 1_800_000_000_000
    private val sample = SampleData.load(Scenario.Standard, now)

    private fun DemoState.run(vararg actions: DemoAction) =
        actions.fold(this) { state, action -> DemoEngine.reduce(state, action, now) }

    private fun assertBooksBalance(state: DemoState) = state.wallets.forEach { wallet ->
        assertEquals(wallet.name, wallet.transactions.map { it.net }.total(), wallet.confirmed + wallet.pending)
    }

    @Test
    fun `sample wallets match the screen specification`() {
        assertEquals(
            listOf("Family Savings" to 12_840_000L, "Business Treasury" to 45_210_000L, "Joint Account" to 2_250_000L),
            sample.visibleWallets.map { it.name to it.confirmed.value },
        )
        assertEquals(listOf("2-of-3", "3-of-5", "2-of-2"), sample.visibleWallets.map { it.threshold.label })
    }

    @Test
    fun `history adds up to the balance in every scenario`() =
        Scenario.entries.forEach { assertBooksBalance(SampleData.load(it, now)) }

    @Test
    fun `no two open proposals hold the same coin`() {
        val state = SampleData.load(Scenario.Busy, now)
        state.wallets.forEach { wallet ->
            val held = state.proposalsFor(wallet.id).filter { it.stage.isOpen }.flatMap { it.plan.inputs }.map { it.id }
            assertEquals(held.distinct(), held)
        }
    }

    @Test
    fun `a spend goes through every stage in order`() {
        val id = SampleData.FAMILY_PROPOSAL
        val before = sample.wallet(SampleData.FAMILY)!!
        var state = sample.run(DemoAction.ApproveProposal(id))
        assertEquals(ProposalStage.CollectingSignatures, state.proposal(id)!!.stage)

        val stages = mutableListOf<ProposalStage>()
        repeat(5) {
            state = state.run(DemoAction.AdvanceProposal(id))
            stages += state.proposal(id)!!.stage
            val sent = state.wallet(SampleData.FAMILY)!!.transactions.size > before.transactions.size
            assertEquals("Sent only once broadcast", stages.last() >= ProposalStage.Broadcast, sent)
        }
        assertEquals(
            listOf(
                ProposalStage.CollectingSignatures, ProposalStage.Finalized, ProposalStage.Broadcast,
                ProposalStage.Confirmed, ProposalStage.Confirmed,
            ),
            stages,
        )
        val after = state.wallet(SampleData.FAMILY)!!
        assertEquals(before.confirmed - state.proposal(id)!!.plan.leaving, after.confirmed)
        assertBooksBalance(state)
    }

    @Test
    fun `creating a proposal neither approves nor sends it`() {
        val state = sample.createProposal()
        val proposal = state.proposals.first { it.initiatorId == Member.YOU && it.label == "Test" }
        assertTrue(proposal.needsYou)
        assertEquals(0, proposal.approvals)
        assertEquals(sample.wallet(SampleData.JOINT), state.wallet(SampleData.JOINT))
    }

    @Test
    fun `coins held by one proposal can't fund another`() {
        val once = sample.createProposal()
        val plan = once.proposals.first { it.label == "Test" }.plan
        val again = DemoAction.CreateProposal(SampleData.JOINT, DemoText.address("x"), "Again", plan)
        assertSame(once, once.run(again))
        val cancelled = once.run(DemoAction.CancelProposal(once.proposals.first { it.label == "Test" }.id))
        assertEquals(cancelled.proposals.size + 1, cancelled.run(again).proposals.size)
    }

    @Test
    fun `a real address is refused`() {
        val plan = (SpendPlanner.plan(sample.spendableCoins(SampleData.JOINT), Sats(1_000), 1, false) as PlanResult.Ready).plan
        val real = "bc1p" + "q".repeat(58)
        assertSame(sample, sample.run(DemoAction.CreateProposal(SampleData.JOINT, real, "", plan)))
    }

    @Test
    fun `a proposal fails once too few members are left to approve it`() {
        // 2-of-3: one rejection leaves two possible approvers, so it stays open.
        val family = sample.run(DemoAction.RejectProposal(SampleData.FAMILY_PROPOSAL))
        assertEquals(ProposalStage.AwaitingApproval, family.proposal(SampleData.FAMILY_PROPOSAL)!!.stage)
        // 2-of-2: one rejection ends it and releases its coins.
        val joint = sample.createProposal()
        val id = joint.proposals.first { it.label == "Test" }.id
        val rejected = joint.run(DemoAction.RejectProposal(id))
        assertEquals(ProposalStage.Rejected, rejected.proposal(id)!!.stage)
        assertTrue(rejected.reservations(SampleData.JOINT).isEmpty())
    }

    @Test
    fun `only the initiator can cancel`() {
        val state = sample.run(DemoAction.CancelProposal(SampleData.FAMILY_PROPOSAL))
        assertEquals(ProposalStage.AwaitingApproval, state.proposal(SampleData.FAMILY_PROPOSAL)!!.stage)
    }

    @Test
    fun `nothing progresses while offline`() {
        val offline = SampleData.load(Scenario.Offline, now)
        assertSame(offline, offline.run(DemoAction.ApproveProposal(SampleData.FAMILY_PROPOSAL)))
        assertSame(offline, offline.run(DemoAction.AdvanceProposal(SampleData.FAMILY_PROPOSAL)))
        assertSame(offline, offline.run(DemoAction.Refresh))
    }

    @Test
    fun `a new wallet is ready only after everyone joins and the backup is verified`() {
        var state = sample.run(DemoAction.CreateWallet("Test", Threshold(2, 3), listOf("alice", "bob")))
        val id = state.wallets.last().id
        fun stage() = state.wallet(id)!!.stage
        state = state.run(DemoAction.VerifyBackup(id))
        assertEquals("Backup can't skip setup", WalletStage.Inviting, stage())
        state = state.run(DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.Inviting, stage())
        state = state.run(DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.Agreeing, stage())
        state = state.run(DemoAction.AdvanceSetup(id), DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.NeedsBackup, stage())
        assertTrue(!state.wallet(id)!!.canReceive)
        state = state.run(DemoAction.VerifyBackup(id))
        assertEquals(WalletStage.Ready, stage())
        assertTrue(state.wallet(id)!!.canReceive)
    }

    @Test
    fun `networks never mix`() {
        val testnet = sample.run(DemoAction.SetBitcoinNetwork(BitcoinNetwork.Testnet))
        assertEquals(listOf(SampleData.PRACTICE), testnet.visibleWallets.map { it.id })
        assertTrue(testnet.visibleInvitations.isEmpty())
        assertEquals(listOf("Practice payment"), testnet.activity(now).map { it.title })

        val created = testnet.run(DemoAction.CreateWallet("Test", Threshold(2, 2), listOf("alice")))
        assertEquals(BitcoinNetwork.Testnet, created.wallets.last().network)
        val moved = created.run(DemoAction.MoveWallet(created.wallets.last().id, -1))
        assertEquals(listOf("Test", "Practice Wallet"), moved.visibleWallets.map { it.name })
        assertEquals(sample.visibleWallets, moved.run(DemoAction.SetBitcoinNetwork(BitcoinNetwork.Mainnet)).visibleWallets)

        val id = "proposal-practice"
        var state = testnet.run(DemoAction.ApproveProposal(id))
        repeat(4) { state = state.run(DemoAction.AdvanceProposal(id)) }
        assertEquals(ProposalStage.Confirmed, state.proposal(id)!!.stage)
        assertEquals(sample.wallet(SampleData.FAMILY), state.wallet(SampleData.FAMILY))
        assertEquals(sample.network.blockHeights[BitcoinNetwork.Mainnet], state.network.blockHeights[BitcoinNetwork.Mainnet])
    }

    @Test
    fun `a decline stops setup`() {
        val state = sample.run(DemoAction.CreateWallet("Test", Threshold(2, 2), listOf("alice")))
        val id = state.wallets.last().id
        val declined = state.run(DemoAction.SimulateDecline(id), DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.Inviting, declined.wallet(id)!!.stage)
        assertNull(declined.run(DemoAction.CancelSetup(id)).wallet(id))
    }

    @Test
    fun `unverified contacts can't join a wallet`() {
        assertSame(sample, sample.run(DemoAction.CreateWallet("Test", Threshold(2, 2), listOf("erin"))))
    }

    @Test
    fun `cancelling setup never removes a finished wallet`() {
        assertNotNull(sample.run(DemoAction.CancelSetup(SampleData.FAMILY)).wallet(SampleData.FAMILY))
    }

    @Test
    fun `removing a contact keeps them in shared wallets`() {
        val state = sample.run(DemoAction.RemoveContact("bob"))
        assertEquals("Bob", state.memberName("bob"))
        assertTrue(state.wallet(SampleData.FAMILY)!!.members.any { it.id == "bob" })
    }

    @Test
    fun `activity asks for action and never prints an amount`() {
        val items = SampleData.load(Scenario.Busy, now).activity(now)
        assertTrue(items.count { it.group == ActivityGroup.ActionRequired } >= 5)
        items.forEach { assertTrue(it.detail, !Regex("""\d\.\d{8}|\d,\d{3}""").containsMatchIn(it.title + it.detail)) }
    }

    private fun DemoState.createProposal(): DemoState {
        val plan = SpendPlanner.plan(spendableCoins(SampleData.JOINT), Sats(100_000), 2, useAll = false) as PlanResult.Ready
        return run(DemoAction.CreateProposal(SampleData.JOINT, DemoText.address("x"), "Test", plan.plan))
    }
}
