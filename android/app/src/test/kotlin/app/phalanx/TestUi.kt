package app.phalanx

import app.phalanx.model.DemoState
import app.phalanx.model.DemoEngine
import app.phalanx.model.DemoAction
import app.phalanx.model.SampleData
import app.phalanx.model.Scenario
import app.phalanx.ui.Ui

/** 27 December 2026, 14:00 UTC, so screenshots don't change from day to day. */
const val TEST_NOW = 1_798_380_000_000

fun sample(scenario: Scenario = Scenario.Standard, vararg actions: DemoAction): DemoState =
    actions.fold(SampleData.load(scenario, TEST_NOW)) { state, action -> DemoEngine.reduce(state, action, TEST_NOW) }

fun testUi(state: DemoState) =
    Ui(state, TEST_NOW, act = {}, go = {}, replace = {}, restart = {}, back = {}, openMenu = {})

/** Every screen, with arguments that exist in the sample data. */
fun allRoutes(state: DemoState): List<Route> {
    val wallet = state.wallet(SampleData.FAMILY)!!
    return listOf(
        Route.Welcome, Route.CreateIdentity, Route.RestoreIdentity, Route.RestoreShare, Route.OnboardingNetwork,
        Route.IdentityBackup(isOnboarding = false), Route.Passphrase(isOnboarding = false), Route.Wallets, Route.Activity, Route.PayNyms, Route.Network, Route.Settings,
        Route.WalletDetail(wallet.id), Route.WalletMembers(wallet.id), Route.WalletInfo(wallet.id),
        Route.WalletBackup(wallet.id), Route.WalletSetup(wallet.id),
        Route.TransactionDetail(wallet.id, wallet.transactions.first().id),
        Route.Receive(wallet.id), Route.Send(wallet.id), Route.WalletDetail(wallet.id, WalletTab.Coins), Route.WalletDetail(wallet.id, WalletTab.Manage),
        Route.CoinDetail(wallet.id, wallet.coins.first().id),
        Route.ProposalReview(SampleData.FAMILY_PROPOSAL), Route.ProposalTransaction(SampleData.FAMILY_PROPOSAL),
        Route.CreateWallet, Route.JoinWallet, Route.InvitationReview("invite-club"),
        Route.MyPayNym, Route.ContactDetail("erin"), Route.DemoScenarios, Route.Licenses,
    )
}
