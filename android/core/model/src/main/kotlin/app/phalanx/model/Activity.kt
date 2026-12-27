package app.phalanx.model

enum class ActivityGroup { ActionRequired, InProgress, Completed }

/** Where opening an activity row leads. */
sealed interface ActivityTarget {
    data class OpenProposal(val id: String) : ActivityTarget
    data class OpenInvitation(val id: String) : ActivityTarget
    data class OpenSetup(val walletId: String) : ActivityTarget
    data object OpenBackup : ActivityTarget
}

data class ActivityItem(
    val group: ActivityGroup,
    val title: String,
    val detail: String,
    val timestamp: Long,
    val target: ActivityTarget,
)

const val BACKUP_REMINDER_MILLIS = 90L * 24 * 60 * 60 * 1000

/** Builds the activity list for the network being looked at. No amounts appear, so hiding balances holds. */
fun DemoState.activity(now: Long): List<ActivityItem> = buildList {
    visibleInvitations.forEach {
        add(
            ActivityItem(
                ActivityGroup.ActionRequired,
                "Invitation to ${it.walletName}",
                "${memberName(it.fromId)} invited you to a ${it.threshold.label} account",
                it.receivedAt,
                ActivityTarget.OpenInvitation(it.id),
            ),
        )
    }
    backup?.takeIf { now - it.checkedAt > BACKUP_REMINDER_MILLIS }?.let {
        add(
            ActivityItem(
                ActivityGroup.ActionRequired, "Check your backup",
                "It was last checked over 90 days ago", it.checkedAt + BACKUP_REMINDER_MILLIS,
                ActivityTarget.OpenBackup,
            ),
        )
    }
    visibleWallets.forEach { wallet ->
        walletItem(wallet)?.let(::add)
        proposalsFor(wallet.id).forEach { add(proposalItem(it)) }
    }
}.sortedByDescending { it.timestamp }

private fun DemoState.walletItem(wallet: Wallet): ActivityItem? {
    return when {
        wallet in missingFromBackup -> ActivityItem(
            ActivityGroup.ActionRequired, "New backup required",
            "${wallet.name} isn't in your last backup", wallet.createdAt,
            ActivityTarget.OpenBackup,
        )
        wallet.stage != WalletStage.Ready && wallet.hasDecline -> ActivityItem(
            ActivityGroup.ActionRequired, "Setup stopped",
            "Someone declined to join ${wallet.name}", wallet.createdAt,
            ActivityTarget.OpenSetup(wallet.id),
        )
        wallet.stage != WalletStage.Ready -> ActivityItem(
            ActivityGroup.InProgress, "Setting up ${wallet.name}",
            "Waiting for participants", wallet.createdAt,
            ActivityTarget.OpenSetup(wallet.id),
        )
        else -> null
    }
}

private fun DemoState.proposalItem(proposal: Proposal): ActivityItem {
    val wallet = wallet(proposal.walletId)
    val required = wallet?.threshold?.required ?: 0
    val (group, status) = when (proposal.stage) {
        ProposalStage.AwaitingApproval ->
            if (proposal.needsYou) {
                ActivityGroup.ActionRequired to "Needs your review"
            } else {
                ActivityGroup.InProgress to "${proposal.approvals} of $required approvals"
            }
        ProposalStage.CollectingSignatures ->
            ActivityGroup.InProgress to "${proposal.signatures} of $required signatures"
        ProposalStage.Finalized -> ActivityGroup.InProgress to "Signed, not broadcast yet"
        ProposalStage.Broadcast -> ActivityGroup.InProgress to "Broadcast, waiting for a block"
        ProposalStage.Confirmed -> ActivityGroup.Completed to "Confirmed"
        ProposalStage.Rejected -> ActivityGroup.Completed to "Declined"
        ProposalStage.Cancelled -> ActivityGroup.Completed to "Cancelled"
        ProposalStage.Expired -> ActivityGroup.Completed to "Expired"
    }
    return ActivityItem(
        group, proposal.label, "${wallet?.name.orEmpty()} · $status", proposal.createdAt,
        ActivityTarget.OpenProposal(proposal.id),
    )
}
