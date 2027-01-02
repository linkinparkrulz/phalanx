package app.phalanx.messagingtest

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.AppTextField
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.LocalPayNymPictures
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.PrimaryButton
import app.phalanx.designsystem.SecondaryButton
import app.phalanx.designsystem.Section
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.ToggleRow
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.decodePicture
import app.phalanx.phone.Actions
import app.phalanx.phone.AddPersonPage
import app.phalanx.phone.BackupPage
import app.phalanx.phone.DojoPage
import app.phalanx.phone.FoundPage
import app.phalanx.phone.LicensePage
import app.phalanx.phone.LicensesPage
import app.phalanx.phone.MyCardPage
import app.phalanx.phone.NewWalletPage
import app.phalanx.phone.Page
import app.phalanx.phone.PayNymPage
import app.phalanx.phone.PersonPage
import app.phalanx.phone.RelayPage
import app.phalanx.phone.RestorePage
import app.phalanx.phone.Screen
import app.phalanx.phone.SessionPage
import app.phalanx.phone.UnsavedBanner
import app.phalanx.phone.and
import app.phalanx.phone.backupText
import app.phalanx.phone.detail
import app.phalanx.phone.listeningText
import app.phalanx.phone.relayLabel
import app.phalanx.phone.short
import app.phalanx.phone.summary
import app.phalanx.phone.title

const val NOTICE = "Testnet4 test · Never send real Bitcoin"

@Composable
fun TestApp(screen: Screen, actions: Actions) {
    val pictures = remember(screen.payNyms) { screen.payNyms.mapNotNull { (code, one) -> decodePicture(one.picture)?.let { code to it } }.toMap() }
    CompositionLocalProvider(LocalPayNymPictures provides pictures) { Pages(screen, actions) }
}

@Composable
private fun Pages(screen: Screen, actions: Actions) = when (val page = screen.page) {
    Page.Opening -> Start(screen) { if (screen.problem == null) LoadingState("Opening") }
    Page.Name -> Start(screen) { NamePage(actions) }
    Page.Home -> HomePage(screen, actions)
    Page.MyCard -> Inner("My card", screen, actions) { MyCardPage(screen, actions) }
    Page.AddPerson -> Inner("Add a person", screen, actions) { AddPersonPage(screen, actions) }
    is Page.Found -> Inner("Add a person", screen, actions) { FoundPage(page.card, screen, actions) }
    Page.PayNym -> Inner("My PayNym", screen, actions) { PayNymPage(screen, actions) }
    is Page.Person -> Inner("PayNym", screen, actions) { PersonPage(page.card, screen, actions) }
    is Page.Relay -> Inner("Choose a Soroban", screen, actions) { RelayPage(page.wallet, screen, actions) }
    Page.Dojo -> if (screen.isSetUp) Inner("Choose a Dojo", screen, actions) { DojoPage(screen, actions) } else Start(screen, "Connect to a Dojo") { DojoPage(screen, actions) }
    Page.NewWallet -> Inner("New collaborative wallet", screen, actions) { NewWalletPage(screen, actions) }
    is Page.Session -> Inner("Collaborative wallet", screen, actions) {
        screen.sessions.find { it.id == page.id }?.let { session -> SessionPage(session, screen, actions) { WalletSection(session, it, screen, actions) } }
    }
    is Page.NewPayment -> Inner("New payment", screen, actions) {
        screen.sessions.find { it.id == page.id }?.let { NewPaymentPage(it, page.draft, screen, actions) }
    }
    is Page.Review -> Inner("Check the payment", screen, actions) {
        screen.sessions.find { it.id == page.id }?.let { ReviewPage(it, page.offer, screen, actions) }
    }
    is Page.Payment -> Inner("Payment", screen, actions) {
        val session = screen.sessions.find { it.id == page.id }
        val payment = screen.payments[page.id]?.payments?.find { it.proposal.id == page.proposal }
        if (session != null && payment != null) PaymentPage(session, payment, screen, actions) else BodyText("This payment isn't on this phone any more.")
    }
    Page.Backup -> Inner("Backup", screen, actions) { BackupPage(screen, actions) }
    Page.Restore -> Inner("Restore from a backup", screen, actions) { RestorePage(screen, actions) }
    Page.Licenses -> Inner("Licenses", screen, actions) { LicensesPage(actions.open) }
    is Page.License -> Inner("License", screen, actions) { LicensePage(page.index) }
    // Only the main app has more pages.
    else -> Unit
}

@Composable
private fun LicensesRow(actions: Actions) = Section("About") {
    NavigationRow("Licenses", "Free software, without any warranty", icon = AppIcons.Document) { actions.open(Page.Licenses) }
}

@Composable
private fun Start(screen: Screen, title: String = "Yumitori messages test", content: @Composable ColumnScope.() -> Unit) = AppScaffold(title, navigation = null) {
    Problem(screen)
    content()
}

@Composable
private fun Inner(title: String, screen: Screen, actions: Actions, content: @Composable ColumnScope.() -> Unit) =
    AppScaffold(title, navigation = { IconAction(AppIcons.Back, "Back", actions.back) }) {
        Problem(screen)
        content()
    }

@Composable
private fun Problem(screen: Screen) {
    screen.problem?.let { StatusBanner("That didn't work", it, Tone.Error) }
}

@Composable
private fun ColumnScope.NamePage(actions: Actions) {
    BodyText(
        "This app tests how phones make a shared wallet and pay from it together, with encrypted messages through a Soroban " +
            "over Tor. It makes a new payment code just for this test, and wallets for Testnet4 only.",
    )
    var name by rememberSaveable { mutableStateOf("") }
    AppTextField(name, { name = it }, "Your name", support = "People you share your card with will see it. For example: Alice.")
    PrimaryButton("Create test identity", { actions.chooseName(name) }, enabled = name.isNotBlank())
    SecondaryButton("Restore from a backup", { actions.open(Page.Restore) })
    LicensesRow(actions)
}

@Composable
private fun HomePage(screen: Screen, actions: Actions) = AppScaffold("Yumitori messages test", navigation = null) {
    Problem(screen)
    val me = screen.me ?: return@AppScaffold
    UnsavedBanner(screen, actions)
    Section("This phone") {
        NavigationRow(me.name, "${short(me.code)} · Show my card", paymentCode = me.code) { actions.open(Page.MyCard) }
        val payNym = screen.payNyms[me.code]?.name
        NavigationRow("PayNym", payNym ?: "Not claimed. Gives your code a public name", icon = AppIcons.Person) { actions.open(Page.PayNym) }
        NavigationRow("Dojo", screen.dojo ?: "Not chosen yet. Choose one to see coins and to send", icon = AppIcons.Coins) { actions.open(Page.Dojo) }
        val relay = me.relay?.let(::relayLabel) ?: "Not chosen yet"
        val whose = if (screen.isRelayBorrowed) "Not your Dojo's" else "For messages"
        NavigationRow("Soroban", "$relay · $whose", icon = AppIcons.Network) { actions.open(Page.Relay()) }
        ToggleRow("Messages", listeningText(screen), screen.isListening, actions.listen)
        NavigationRow("Backup", backupText(screen), icon = AppIcons.Lock) { actions.open(Page.Backup) }
    }
    if (screen.sessions.isNotEmpty()) {
        Section("Shared wallets") {
            for (session in screen.sessions) {
                NavigationRow(session.terms.walletName, summary(session, screen), paymentCode = session.initiator.value) {
                    actions.open(Page.Session(session.id))
                }
            }
        }
    }
    Section("PayNyms") {
        val followed = screen.follows.map { it.code }.toSet()
        for (person in screen.contacts) {
            val hint = if (person.code in followed) " · Following" else ""
            NavigationRow(person.name, screen.detail(person) + hint, paymentCode = person.code) { actions.open(Page.Person(person)) }
        }
        NavigationRow("Add a person", "With their card or PayNym", icon = AppIcons.Add) { actions.open(Page.AddPerson) }
    }
    if (screen.contacts.isNotEmpty()) PrimaryButton("Create collaborative wallet", { actions.open(Page.NewWallet) })
    LicensesRow(actions)
}
