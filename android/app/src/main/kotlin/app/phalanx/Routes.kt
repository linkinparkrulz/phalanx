package app.phalanx

import kotlinx.serialization.Serializable

enum class WalletTab(val title: String) { History("History"), Coins("Coins"), Manage("Manage") }

sealed interface Route {
    /** Reached before there is an identity. */
    sealed interface Onboarding : Route

    /** Listed in the menu, and shown with a menu button instead of a back arrow. */
    sealed interface TopLevel : Route

    /** Shows secrets in a finished app, so it never appears in screenshots or recent apps. */
    sealed interface Sensitive : Route

    @Serializable data object Welcome : Onboarding
    @Serializable data object CreateIdentity : Onboarding
    @Serializable data object RestoreIdentity : Onboarding, Sensitive
    @Serializable data object RestoreShare : Onboarding, Sensitive
    @Serializable data object OnboardingNetwork : Onboarding

    @Serializable data object Wallets : TopLevel
    @Serializable data object Activity : TopLevel
    @Serializable data object PayNyms : TopLevel
    @Serializable data object Network : TopLevel
    @Serializable data object Settings : TopLevel

    @Serializable data class IdentityBackup(val isOnboarding: Boolean) : Route, Sensitive
    @Serializable data class Passphrase(val isOnboarding: Boolean) : Route, Sensitive
    @Serializable data class WalletDetail(val id: String, val tab: WalletTab = WalletTab.History) : Route
    @Serializable data class WalletMembers(val id: String) : Route
    @Serializable data class WalletInfo(val id: String) : Route
    @Serializable data class WalletBackup(val id: String) : Route, Sensitive
    @Serializable data class WalletSetup(val id: String) : Route
    @Serializable data class TransactionDetail(val walletId: String, val id: String) : Route
    @Serializable data class Receive(val walletId: String) : Route
    @Serializable data class Send(val walletId: String) : Route
    @Serializable data class CoinDetail(val walletId: String, val coinId: String) : Route
    @Serializable data class ProposalReview(val id: String) : Route
    @Serializable data class ProposalTransaction(val id: String) : Route
    @Serializable data object CreateWallet : Route
    @Serializable data object JoinWallet : Route
    @Serializable data class InvitationReview(val id: String) : Route
    @Serializable data object MyPayNym : Route
    @Serializable data class ContactDetail(val id: String) : Route
    @Serializable data object DemoScenarios : Route
    @Serializable data object Licenses : Route
}
