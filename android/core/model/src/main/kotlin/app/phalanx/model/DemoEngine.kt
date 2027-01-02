package app.phalanx.model

sealed interface DemoAction {
    /** Ends the welcome screens: makes a new wallet, or brings back what [path] would hold. */
    data class FinishSetup(val path: SetupPath) : DemoAction
    data object ClaimPayNym : DemoAction

    /** Taproot stays out of the way until it's turned on or holds coins. */
    data class ShowTaproot(val isShown: Boolean) : DemoAction

    /** Writes a new `yumitori.txt` with everything that has finished setup. */
    data object MakeBackup : DemoAction
    data object CheckBackup : DemoAction
    data class LoadScenario(val scenario: Scenario) : DemoAction

    data object ToggleBalances : DemoAction
    data class SetDenomination(val denomination: Denomination) : DemoAction
    data class SetAppLock(val enabled: Boolean) : DemoAction
    data class SetBlockScreenshots(val enabled: Boolean) : DemoAction

    data class SetBackend(val backend: Backend) : DemoAction
    data class SetBitcoinNetwork(val network: BitcoinNetwork) : DemoAction
    data class SetOnline(val online: Boolean) : DemoAction
    data object Refresh : DemoAction

    data class CreateWallet(val name: String, val threshold: Threshold, val contactIds: List<String>) : DemoAction
    data class RenameWallet(val id: String, val name: String) : DemoAction
    /** Moves an account within its own list, [by] places down or up. */
    data class MoveWallet(val id: String, val by: Int) : DemoAction
    data class AdvanceSetup(val id: String) : DemoAction
    data class SimulateDecline(val id: String) : DemoAction
    data class CancelSetup(val id: String) : DemoAction
    data class AcceptInvitation(val id: String) : DemoAction
    data class DeclineInvitation(val id: String) : DemoAction
    data class NextAddress(val walletId: String) : DemoAction

    data class LabelCoin(val walletId: String, val coinId: String, val label: String) : DemoAction
    data class ToggleFreeze(val walletId: String, val coinId: String) : DemoAction
    data class LabelTransaction(val walletId: String, val id: String, val label: String) : DemoAction

    /** Pays from a personal account, which needs nobody else. */
    data class SendPayment(
        val walletId: String,
        val recipient: String,
        val label: String,
        val plan: SpendPlan,
    ) : DemoAction

    /** Mines a block with a payment that is waiting for one. */
    data class ConfirmTransaction(val walletId: String, val id: String) : DemoAction

    data class CreateProposal(
        val walletId: String,
        val recipient: String,
        val label: String,
        val plan: SpendPlan,
    ) : DemoAction
    data class ApproveProposal(val id: String) : DemoAction
    data class RejectProposal(val id: String) : DemoAction
    data class CancelProposal(val id: String) : DemoAction

    /** Plays the next thing the other participants or the network would do. */
    data class AdvanceProposal(val id: String) : DemoAction

    data class AddContact(val name: String) : DemoAction
    data class VerifyContact(val id: String) : DemoAction
    data class RemoveContact(val id: String) : DemoAction
}

/** All demo behaviour, as a pure function. Nothing here signs, stores or sends anything. */
object DemoEngine {
    const val PROPOSAL_LIFETIME_MILLIS = 3L * 24 * 60 * 60 * 1000

    fun reduce(state: DemoState, action: DemoAction, now: Long): DemoState = when (action) {
        is DemoAction.FinishSetup -> finishSetup(state, action.path, now)
        DemoAction.ClaimPayNym ->
            // It comes from the personal wallet, so there is nothing to claim without one.
            if (!state.hasPersonalWallet || state.identity != null) state
            else state.copy(identity = SampleData.identity, contacts = state.contacts.ifEmpty { SampleData.contacts })
        is DemoAction.ShowTaproot -> showTaproot(state, action.isShown, now)
        DemoAction.MakeBackup -> makeBackup(state, now)
        DemoAction.CheckBackup -> state.copy(backup = state.backup?.copy(checkedAt = now))
        is DemoAction.LoadScenario -> SampleData.load(action.scenario, now, state.settings, state.network.bitcoin)

        DemoAction.ToggleBalances -> state.settings { copy(hideBalances = !hideBalances) }
        is DemoAction.SetDenomination -> state.settings { copy(denomination = action.denomination) }
        is DemoAction.SetAppLock -> state.settings { copy(appLock = action.enabled) }
        is DemoAction.SetBlockScreenshots -> state.settings { copy(blockScreenshots = action.enabled) }

        is DemoAction.SetBackend -> state.copy(network = state.network.copy(backend = action.backend))
        is DemoAction.SetBitcoinNetwork -> state.copy(network = state.network.copy(bitcoin = action.network))
        is DemoAction.SetOnline -> state.copy(
            network = state.network.copy(
                isOnline = action.online,
                lastSync = if (action.online) now else state.network.lastSync,
            ),
        )
        DemoAction.Refresh ->
            if (state.network.isOnline) state.copy(network = state.network.copy(lastSync = now)) else state

        is DemoAction.CreateWallet -> createWallet(state, action, now)
        is DemoAction.RenameWallet -> {
            val name = action.name.trim()
            if (name.isEmpty()) state else state.updateWallet(action.id) { it.copy(name = name) }
        }
        is DemoAction.MoveWallet -> moveWallet(state, action)
        is DemoAction.AdvanceSetup -> advanceSetup(state, action.id)
        is DemoAction.SimulateDecline -> state.updateWallet(action.id) { wallet ->
            val target = wallet.members.firstOrNull { it.state.isUndecided }
            if (wallet.stage != WalletStage.Inviting || target == null) wallet
            else wallet.withMember(target.id, MemberState.Declined)
        }
        is DemoAction.CancelSetup ->
            state.copy(wallets = state.wallets.filterNot { it.id == action.id && it.stage != WalletStage.Ready })
        is DemoAction.AcceptInvitation -> acceptInvitation(state, action.id, now)
        is DemoAction.DeclineInvitation ->
            state.copy(invitations = state.invitations.filterNot { it.id == action.id })
        is DemoAction.NextAddress -> state.updateWallet(action.walletId) {
            if (it.canReceive) it.copy(receiveIndex = it.receiveIndex + 1) else it
        }

        is DemoAction.LabelCoin -> state.updateCoin(action.walletId, action.coinId) { it.copy(label = action.label.trim()) }
        is DemoAction.ToggleFreeze -> state.updateCoin(action.walletId, action.coinId) { it.copy(isFrozen = !it.isFrozen) }
        is DemoAction.LabelTransaction -> state.updateWallet(action.walletId) { wallet ->
            wallet.copy(
                transactions = wallet.transactions.map {
                    if (it.id == action.id) it.copy(label = action.label.trim()) else it
                },
            )
        }

        is DemoAction.SendPayment -> sendPayment(state, action, now)
        is DemoAction.ConfirmTransaction -> {
            val isWaiting = state.wallet(action.walletId)?.transactions.orEmpty().any { it.id == action.id && !it.isConfirmed }
            if (state.network.isOnline && isWaiting) mine(state, action.walletId, action.id) else state
        }
        is DemoAction.CreateProposal -> createProposal(state, action, now)
        is DemoAction.ApproveProposal -> approve(state, action.id)
        is DemoAction.RejectProposal -> reject(state, action.id)
        is DemoAction.CancelProposal -> state.updateProposal(action.id) {
            // Once broadcast, a payment can't be called back. Only its initiator can cancel before.
            if (it.stage.isOpen && it.initiatorId == Member.YOU) it.copy(stage = ProposalStage.Cancelled) else it
        }
        is DemoAction.AdvanceProposal -> advanceProposal(state, action.id, now)

        is DemoAction.AddContact -> state.copy(
            contacts = state.contacts + Contact(
                id = "contact-${state.sequence}", name = action.name.trim(),
                isVerified = false, youFollow = true, followsYou = false,
            ),
            sequence = state.sequence + 1,
        )
        is DemoAction.VerifyContact -> state.updateContact(action.id) { it.copy(isVerified = true) }
        // Membership is separate, so the person stays in shared wallets and keeps their name there.
        is DemoAction.RemoveContact -> state.updateContact(action.id) { it.copy(youFollow = false) }
    }

    private fun finishSetup(state: DemoState, path: SetupPath, now: Long): DemoState {
        val restored = SampleData.restored(path, now, state.network)
        val known = state.wallets.map { it.id }.toSet()
        return state.copy(
            isSetUp = true,
            identity = state.identity ?: restored.identity,
            contacts = state.contacts.ifEmpty { restored.contacts },
            wallets = state.wallets + restored.wallets.filterNot { it.id in known },
            backup = state.backup ?: restored.backup,
            network = restored.network,
        )
    }

    private fun showTaproot(state: DemoState, isShown: Boolean, now: Long): DemoState {
        val existing = state.personalAccounts.find { it.personal == PersonalAccount.Taproot }
        return when {
            isShown && existing == null && state.hasPersonalWallet -> {
                val account = SampleData.emptyAccount(PersonalAccount.Taproot, state.network.bitcoin, now)
                val position = state.wallets.indexOfLast { it.isPersonal } + 1
                state.copy(wallets = state.wallets.take(position) + account + state.wallets.drop(position))
            }
            // Never hides coins or the record of them.
            !isShown && existing != null && existing.transactions.isEmpty() -> state.copy(wallets = state.wallets - existing)
            else -> state
        }
    }

    private fun makeBackup(state: DemoState, now: Long): DemoState {
        val (covered, unfinished) = state.wallets.partition { it.stage >= WalletStage.NeedsBackup }
        if (covered.isEmpty()) return state
        return state.copy(
            backup = Backup(madeAt = now, checkedAt = now, covers = covered.map { it.id }.toSet()),
            wallets = state.wallets.map { if (it in unfinished) it else it.copy(stage = WalletStage.Ready) },
        )
    }

    private val MemberState.isUndecided get() = this == MemberState.Waiting || this == MemberState.Offline

    private fun createWallet(state: DemoState, action: DemoAction.CreateWallet, now: Long): DemoState {
        val contacts = action.contactIds.distinct().mapNotNull(state::contact).filter { it.isVerified }
        if (action.name.isBlank() || contacts.size != action.threshold.total - 1) return state
        val wallet = Wallet(
            id = "wallet-${state.sequence}",
            name = action.name.trim(),
            network = state.network.bitcoin,
            threshold = action.threshold,
            members = listOf(Member(Member.YOU, "You", MemberState.Ready)) +
                contacts.mapIndexed { index, contact ->
                    val offline = index > 0 && index == contacts.lastIndex
                    Member(contact.id, contact.name, if (offline) MemberState.Offline else MemberState.Waiting)
                },
            stage = WalletStage.Inviting,
            createdAt = now,
        )
        return state.copy(wallets = state.wallets + wallet, sequence = state.sequence + 1)
    }

    private fun moveWallet(state: DemoState, action: DemoAction.MoveWallet): DemoState {
        // Personal and shared accounts have lists of their own.
        val wallet = state.visibleWallets.find { it.id == action.id } ?: return state
        val visible = state.visibleWallets.filter { it.isPersonal == wallet.isPersonal }
        val position = visible.indexOf(wallet) + action.by
        if (position !in visible.indices) return state
        val reordered = (visible - wallet).toMutableList().also { it.add(position, wallet) }.iterator()
        // Every other account keeps its place.
        return state.copy(wallets = state.wallets.map { if (it in visible) reordered.next() else it })
    }

    private fun advanceSetup(state: DemoState, id: String): DemoState {
        if (!state.network.isOnline) return state
        return state.updateWallet(id) { wallet ->
            val next = wallet.members.firstOrNull { it.state.isUndecided }
            when {
                wallet.hasDecline -> wallet
                wallet.stage == WalletStage.Inviting && next != null -> {
                    val updated = wallet.withMember(next.id, MemberState.Ready)
                    if (updated.members.any { it.state.isUndecided }) updated
                    else updated.copy(stage = WalletStage.Agreeing)
                }
                wallet.stage == WalletStage.Agreeing -> wallet.copy(stage = WalletStage.NeedsBackup)
                else -> wallet
            }
        }
    }

    private fun acceptInvitation(state: DemoState, id: String, now: Long): DemoState {
        val invitation = state.invitations.find { it.id == id } ?: return state
        val wallet = Wallet(
            id = "wallet-${state.sequence}",
            name = invitation.walletName,
            network = invitation.network,
            threshold = invitation.threshold,
            members = invitation.memberIds.map {
                Member(it, state.memberName(it), MemberState.Ready)
            } + Member(Member.YOU, "You", MemberState.Ready),
            stage = WalletStage.Agreeing,
            createdAt = now,
        )
        return state.copy(
            wallets = state.wallets + wallet,
            invitations = state.invitations - invitation,
            sequence = state.sequence + 1,
        )
    }

    /** Coins from one account only, all free to spend, going to a sample address. */
    private fun canSpend(state: DemoState, wallet: Wallet, recipient: String, plan: SpendPlan): Boolean {
        val spendable = state.spendableCoins(wallet.id).map { it.id }.toSet()
        return wallet.stage == WalletStage.Ready &&
            DemoText.isDemoAddress(recipient) &&
            plan.inputs.isNotEmpty() &&
            plan.inputs.all { it.id in spendable }
    }

    private fun sendPayment(state: DemoState, action: DemoAction.SendPayment, now: Long): DemoState {
        val wallet = state.wallet(action.walletId) ?: return state
        val canSend = wallet.isPersonal && state.network.isOnline && canSpend(state, wallet, action.recipient, action.plan)
        if (!canSend) return state
        val label = action.label.trim().ifEmpty { "Payment" }
        val transaction = SampleData.spend("payment-${state.sequence}", label, action.recipient, action.plan, wallet.script, now)
        return state.record(wallet.id, transaction, action.plan).copy(sequence = state.sequence + 1)
    }

    private fun createProposal(state: DemoState, action: DemoAction.CreateProposal, now: Long): DemoState {
        val wallet = state.wallet(action.walletId) ?: return state
        if (wallet.isPersonal || !canSpend(state, wallet, action.recipient, action.plan)) return state
        val proposal = Proposal(
            id = "proposal-${state.sequence}",
            walletId = wallet.id,
            initiatorId = Member.YOU,
            label = action.label.trim().ifEmpty { "Payment" },
            recipient = action.recipient,
            plan = action.plan,
            createdAt = now,
            expiresAt = now + PROPOSAL_LIFETIME_MILLIS,
            // Creating a proposal is not approving it. The initiator reviews it like anyone else.
            decisions = wallet.members.associate { it.id to MemberDecision.Waiting },
            stage = ProposalStage.AwaitingApproval,
        )
        return state.copy(proposals = listOf(proposal) + state.proposals, sequence = state.sequence + 1)
    }

    private fun approve(state: DemoState, id: String): DemoState {
        val proposal = state.proposal(id) ?: return state
        if (!state.network.isOnline || !proposal.needsYou) return state
        return decide(state, proposal, Member.YOU, MemberDecision.Approved)
    }

    private fun reject(state: DemoState, id: String): DemoState {
        val proposal = state.proposal(id) ?: return state
        if (!state.network.isOnline || !proposal.needsYou) return state
        return decide(state, proposal, Member.YOU, MemberDecision.Rejected)
    }

    private fun decide(state: DemoState, proposal: Proposal, memberId: String, decision: MemberDecision): DemoState {
        val threshold = state.wallet(proposal.walletId)?.threshold ?: return state
        val updated = proposal.copy(decisions = proposal.decisions + (memberId to decision))
        val rejections = updated.decisions.values.count { it == MemberDecision.Rejected }
        val stage = when {
            updated.approvals >= threshold.required -> ProposalStage.CollectingSignatures
            threshold.total - rejections < threshold.required -> ProposalStage.Rejected
            else -> ProposalStage.AwaitingApproval
        }
        return state.updateProposal(proposal.id) { updated.copy(stage = stage) }
    }

    private fun advanceProposal(state: DemoState, id: String, now: Long): DemoState {
        val proposal = state.proposal(id) ?: return state
        if (!state.network.isOnline) return state
        return when (proposal.stage) {
            ProposalStage.AwaitingApproval -> {
                val next = proposal.decisions.entries
                    .firstOrNull { it.key != Member.YOU && it.value == MemberDecision.Waiting }
                    ?: return state
                decide(state, proposal, next.key, MemberDecision.Approved)
            }
            ProposalStage.CollectingSignatures -> {
                val required = state.wallet(proposal.walletId)?.threshold?.required ?: return state
                val next = proposal.decisions.entries.firstOrNull { it.value == MemberDecision.Approved }
                    ?: return state
                val updated = proposal.copy(decisions = proposal.decisions + (next.key to MemberDecision.Signed))
                state.updateProposal(id) {
                    if (updated.signatures >= required) updated.copy(stage = ProposalStage.Finalized) else updated
                }
            }
            ProposalStage.Finalized -> broadcast(state, proposal, now)
            ProposalStage.Broadcast -> {
                val transactionId = proposal.transactionId ?: return state
                mine(state, proposal.walletId, transactionId)
            }
            else -> state
        }
    }

    private fun broadcast(state: DemoState, proposal: Proposal, now: Long): DemoState {
        val script = state.wallet(proposal.walletId)?.script ?: return state
        val transaction = SampleData.spend(
            proposal.id, proposal.label, proposal.recipient, proposal.plan, script, now, proposalId = proposal.id,
        )
        return state
            .updateProposal(proposal.id) {
                it.copy(stage = ProposalStage.Broadcast, transactionId = transaction.id)
            }
            .record(proposal.walletId, transaction, proposal.plan)
    }

    /** Takes the spent coins out of an account and puts the payment and its change in. */
    private fun DemoState.record(walletId: String, transaction: Transaction, plan: SpendPlan): DemoState {
        val spent = plan.inputs.map { it.id }.toSet()
        return updateWallet(walletId) { wallet ->
            wallet.copy(
                coins = wallet.coins.filterNot { it.id in spent } + SampleData.ownedCoins(transaction),
                transactions = listOf(transaction) + wallet.transactions,
            )
        }
    }

    /** Adds a block that holds one waiting transaction. */
    private fun mine(state: DemoState, walletId: String, transactionId: String): DemoState {
        val network = state.wallet(walletId)?.network ?: return state
        val height = state.network.blockHeights.getValue(network) + 1
        // A new block adds a confirmation to everything on that network already in one.
        val wallets = state.wallets.map { wallet ->
            if (wallet.network != network) wallet else wallet.copy(
                coins = wallet.coins.map {
                    if (it.isConfirmed || it.id.startsWith(transactionId)) it.copy(confirmations = it.confirmations + 1) else it
                },
                transactions = wallet.transactions.map {
                    when {
                        it.id == transactionId -> it.copy(confirmations = 1, blockHeight = height)
                        it.isConfirmed -> it.copy(confirmations = it.confirmations + 1)
                        else -> it
                    }
                },
            )
        }
        return state.copy(
            wallets = wallets,
            network = state.network.copy(blockHeights = state.network.blockHeights + (network to height)),
            proposals = state.proposals.map {
                if (it.transactionId == transactionId) it.copy(stage = ProposalStage.Confirmed) else it
            },
        )
    }

    private inline fun DemoState.settings(change: Settings.() -> Settings) = copy(settings = settings.change())

    private inline fun DemoState.updateWallet(id: String, change: (Wallet) -> Wallet) =
        copy(wallets = wallets.map { if (it.id == id) change(it) else it })

    private inline fun DemoState.updateProposal(id: String, change: (Proposal) -> Proposal) =
        copy(proposals = proposals.map { if (it.id == id) change(it) else it })

    private inline fun DemoState.updateContact(id: String, change: (Contact) -> Contact) =
        copy(contacts = contacts.map { if (it.id == id) change(it) else it })

    private inline fun DemoState.updateCoin(walletId: String, coinId: String, change: (Coin) -> Coin) =
        updateWallet(walletId) { wallet ->
            wallet.copy(coins = wallet.coins.map { if (it.id == coinId) change(it) else it })
        }

    private fun Wallet.withMember(id: String, state: MemberState) =
        copy(members = members.map { if (it.id == id) it.copy(state = state) else it })
}
