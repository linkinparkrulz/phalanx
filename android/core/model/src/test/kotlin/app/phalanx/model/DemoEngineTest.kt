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
            listOf("Deposit" to 1_450_000L, "Taproot" to 350_000L),
            sample.personalAccounts.map { it.name to it.confirmed.value },
        )
        assertEquals(
            listOf("Family Vault" to 35_000_000L, "Business Treasury" to 125_000_000L, "Joint Account" to 2_250_000L),
            sample.sharedAccounts.map { it.name to it.confirmed.value },
        )
        assertEquals(listOf("2-of-3", "3-of-5", "2-of-2"), sample.sharedAccounts.map { it.threshold.label })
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
        state = state.run(DemoAction.MakeBackup)
        assertEquals("Backup can't skip setup", WalletStage.Inviting, stage())
        state = state.run(DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.Inviting, stage())
        state = state.run(DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.Agreeing, stage())
        state = state.run(DemoAction.AdvanceSetup(id), DemoAction.AdvanceSetup(id))
        assertEquals(WalletStage.NeedsBackup, stage())
        assertTrue(!state.wallet(id)!!.canReceive)
        assertEquals("The last backup came before it", listOf(id), state.missingFromBackup.map { it.id })
        assertTrue(state.activity(now).any { it.title == "New backup required" })
        state = state.run(DemoAction.MakeBackup)
        assertTrue(state.missingFromBackup.isEmpty())
        assertEquals(WalletStage.Ready, stage())
        assertTrue(state.wallet(id)!!.canReceive)
    }

    private fun setUp(path: SetupPath, from: DemoState = SampleData.load(Scenario.Start, now)) = from.run(DemoAction.FinishSetup(path))

    @Test
    fun `each restore brings back only what it can`() {
        listOf(SetupPath.Words, SetupPath.Ashigaru, SetupPath.Samourai).forEach {
            val state = setUp(it)
            assertTrue("$it", state.hasPersonalWallet && state.identity != null)
            assertTrue("$it can't restore a share", state.wallets.all(Wallet::isPersonal))
            assertNull("$it", state.backup)
            val hasLabels = state.wallets.flatMap { wallet -> wallet.transactions }.any { transaction -> transaction.label.isNotEmpty() }
            assertEquals("Words hold no labels", it != SetupPath.Words, hasLabels)
            assertEquals("Words hold no contacts", it != SetupPath.Words, state.contacts.isNotEmpty())
        }
        val complete = setUp(SetupPath.Phalanx)
        assertTrue(complete.hasPersonalWallet && complete.sharedAccounts.isNotEmpty() && complete.missingFromBackup.isEmpty())
        val share = setUp(SetupPath.Share)
        assertTrue(!share.hasPersonalWallet && share.identity == null)
        assertEquals(listOf(SampleData.FAMILY), share.missingFromBackup.map { it.id })
        assertSame("A PayNym needs a personal wallet", share, share.run(DemoAction.ClaimPayNym))
        assertEquals(6, SetupPath.entries.size)
    }

    @Test
    fun `restoring takes the network from the file`() {
        val testnet = SampleData.load(Scenario.Start, now).run(DemoAction.SetBitcoinNetwork(BitcoinNetwork.Testnet), DemoAction.SetBackend(Backend.PersonalDojo))
        assertEquals(BitcoinNetwork.Mainnet, setUp(SetupPath.Ashigaru, testnet).network.bitcoin)
        assertEquals(BitcoinNetwork.Testnet, setUp(SetupPath.Create, testnet).network.bitcoin)
        assertEquals(Backend.PersonalDojo, setUp(SetupPath.Ashigaru, testnet).network.backend)
    }

    @Test
    fun `a personal wallet joins shared accounts that are already here`() {
        val state = setUp(SetupPath.Create, setUp(SetupPath.Share)).run(DemoAction.ClaimPayNym)
        assertEquals(listOf("Family Vault"), state.sharedAccounts.map { it.name })
        assertEquals(listOf("Deposit"), state.personalAccounts.map { it.name })
        assertNotNull(state.identity)
        // Restoring participation again doesn't touch what is here.
        assertEquals(sample.wallets, setUp(SetupPath.Share, sample).wallets)
    }

    @Test
    fun `special accounts are kept but never spent or added to the balance`() {
        val state = SampleData.load(Scenario.Restored, now)
        val postmix = state.wallet(SampleData.POSTMIX)!!
        assertTrue(postmix.confirmed > Sats.Zero && !postmix.canReceive)
        assertTrue(state.spendableCoins(postmix.id).isEmpty())
        assertEquals(listOf("Deposit", "Legacy"), state.spendableAccounts.map { it.name })
        val plan = (SpendPlanner.plan(postmix.coins, Sats(1_000), 1, false, postmix.script) as PlanResult.Ready).plan
        assertSame(state, state.run(DemoAction.SendPayment(postmix.id, DemoText.address("x"), "", plan)))
    }

    @Test
    fun `a personal payment is sent at once and needs a connection`() {
        val deposit = sample.wallet(SampleData.DEPOSIT)!!
        val plan = (SpendPlanner.plan(sample.spendableCoins(deposit.id), Sats(100_000), 5, false, deposit.script) as PlanResult.Ready).plan
        val send = DemoAction.SendPayment(deposit.id, DemoText.address("x"), "Lunch", plan)
        val offline = sample.run(DemoAction.SetOnline(false))
        assertSame(offline, offline.run(send))
        assertSame("Only proposals spend shared coins", sample, sample.run(send.copy(walletId = SampleData.FAMILY)))
        assertSame(sample, sample.run(DemoAction.CreateProposal(deposit.id, DemoText.address("x"), "", plan)))

        val sent = sample.run(send)
        assertBooksBalance(sent)
        assertEquals(sample.proposals, sent.proposals)
        val transaction = sent.wallet(deposit.id)!!.transactions.first()
        assertTrue(!transaction.isConfirmed && transaction.net == -plan.leaving)
        val mined = sent.run(DemoAction.ConfirmTransaction(deposit.id, transaction.id))
        assertBooksBalance(mined)
        assertEquals(1, mined.wallet(deposit.id)!!.transactions.first().confirmations)
        assertEquals(deposit.confirmed - plan.leaving, mined.wallet(deposit.id)!!.confirmed)
    }

    @Test
    fun `Taproot is optional until it holds coins`() {
        val empty = SampleData.load(Scenario.Empty, now)
        val shown = empty.run(DemoAction.ShowTaproot(true))
        assertEquals(listOf("Deposit", "Taproot"), shown.personalAccounts.map { it.name })
        assertEquals(empty.wallets, shown.run(DemoAction.ShowTaproot(false)).wallets)
        assertSame("Hiding it would hide coins", sample, sample.run(DemoAction.ShowTaproot(false)))
    }

    @Test
    fun `accounts move any distance within their own list`() {
        val moved = sample.run(DemoAction.MoveWallet(SampleData.JOINT, -2))
        assertEquals(listOf("Joint Account", "Family Vault", "Business Treasury"), moved.sharedAccounts.map { it.name })
        assertEquals(sample.personalAccounts, moved.personalAccounts)
        assertSame(sample, sample.run(DemoAction.MoveWallet(SampleData.FAMILY, -1)))
    }

    @Test
    fun `networks never mix`() {
        val testnet = sample.run(DemoAction.SetBitcoinNetwork(BitcoinNetwork.Testnet))
        assertEquals(listOf(SampleData.PRACTICE), testnet.sharedAccounts.map { it.id })
        assertEquals(listOf("Deposit"), testnet.personalAccounts.map { it.name })
        assertTrue(testnet.visibleInvitations.isEmpty())
        assertEquals(listOf("Practice payment"), testnet.activity(now).map { it.title })

        val created = testnet.run(DemoAction.CreateWallet("Test", Threshold(2, 2), listOf("alice")))
        assertEquals(BitcoinNetwork.Testnet, created.wallets.last().network)
        val moved = created.run(DemoAction.MoveWallet(created.wallets.last().id, -1))
        assertEquals(listOf("Test", "Practice Wallet"), moved.sharedAccounts.map { it.name })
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
