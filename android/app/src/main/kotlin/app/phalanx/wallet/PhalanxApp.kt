package app.phalanx.wallet

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.graphics.vector.ImageVector
import app.phalanx.collaboration.CollaborationSession
import app.phalanx.collaboration.SessionId
import app.phalanx.collaboration.TransportState
import app.phalanx.designsystem.AmountDisplay
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppMenu
import app.phalanx.designsystem.AppScaffold
import app.phalanx.designsystem.EmptyState
import app.phalanx.designsystem.IconAction
import app.phalanx.designsystem.LoadingState
import app.phalanx.designsystem.LocalPayNymPictures
import app.phalanx.designsystem.MenuButton
import app.phalanx.designsystem.MenuItem
import app.phalanx.designsystem.NetworkIndicator
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.designsystem.StatusBanner
import app.phalanx.designsystem.Tone
import app.phalanx.designsystem.decodePicture
import app.phalanx.dojo.TorState
import app.phalanx.model.BitcoinNetwork
import app.phalanx.phone.Actions
import app.phalanx.phone.AddPersonPage
import app.phalanx.phone.DojoPage
import app.phalanx.phone.FoundPage
import app.phalanx.phone.LicensePage
import app.phalanx.phone.LicensesPage
import app.phalanx.phone.MyCardPage
import app.phalanx.phone.Page
import app.phalanx.phone.RelayPage
import app.phalanx.phone.RestorePage
import app.phalanx.phone.Screen
import kotlinx.coroutines.launch

/** The pages that only this app has. */
sealed interface MainPage : Page {
    data object Start : MainPage
    data object Activity : MainPage {
        override val isTop get() = true
    }
    data object PayNyms : MainPage {
        override val isTop get() = true
    }
    data object Network : MainPage {
        override val isTop get() = true
    }
    data object Settings : MainPage {
        override val isTop get() = true
    }
    data object Lock : MainPage
    data object Dice : MainPage
    data class Receive(override val id: SessionId) : MainPage, Page.OfWallet
    data class Participants(override val id: SessionId) : MainPage, Page.OfWallet
    data class Details(override val id: SessionId) : MainPage, Page.OfWallet
    data class Transaction(override val id: SessionId, val txid: String) : MainPage, Page.OfWallet
}

/** Everything a screen needs: what to show, and where its taps go. */
class Ui(
    val screen: Screen,
    val actions: Actions,
    val settings: Settings,
    val change: ((Settings) -> Settings) -> Unit,
    val dice: Dice,
    val lock: AppLock,
    val openMenu: () -> Unit = {},
) {
    fun open(page: Page) = actions.open(page)

    fun showAmounts() = change { it.copy(hideBalances = false) }
}

const val NOTICE = "Never send real Bitcoin"

/** Everything goes through all three: Tor, the Dojo's Soroban, and this phone looking at it. */
val Screen.isConnected get() = isListening && listeningProblem == null && tor is TorState.On && connections[me?.relay] == TransportState.CONNECTED

/** Those that can hold coins. The rest are still being made, or never were. */
val Screen.finished get() = sessions.filter { it.canPay }

private class Destination(val page: Page, val title: String, val icon: ImageVector)

private val menu = listOf(
    Destination(Page.Home, "Accounts", AppIcons.Wallet),
    Destination(MainPage.Activity, "Activity", AppIcons.Activity),
    Destination(MainPage.PayNyms, "PayNyms", AppIcons.People),
    Destination(MainPage.Network, "Network", AppIcons.Network),
    Destination(MainPage.Settings, "Settings", AppIcons.Settings),
)

@Composable
fun PhalanxApp(screen: Screen, actions: Actions, settings: Settings, change: ((Settings) -> Settings) -> Unit, dice: Dice, lock: AppLock) {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val pictures = remember(screen.payNyms) { screen.payNyms.mapNotNull { (code, one) -> decodePicture(one.picture)?.let { code to it } }.toMap() }
    val ui = Ui(screen, actions, settings, change, dice, lock) { scope.launch { drawer.open() } }
    val selected = menu.indexOfFirst { it.page == screen.page }

    SecureWindow(settings.blockScreenshots || screen.page in setOf(Page.Backup, Page.Restore, MainPage.Dice))
    PhalanxTheme(AmountDisplay(settings.hideBalances, settings.denomination, BitcoinNetwork.Testnet), NOTICE) {
        CompositionLocalProvider(LocalPayNymPictures provides pictures) {
            ModalNavigationDrawer(
                drawerState = drawer,
                gesturesEnabled = drawer.isOpen || selected >= 0,
                drawerContent = {
                    val count = happenings(screen).count { it.group == Group.ActionRequired }
                    AppMenu(
                        menu.map {
                            MenuItem(it.title, it.icon, if (it.page == MainPage.Activity && count > 0) "$count to review" else null) {
                                scope.launch { drawer.close() }
                                actions.open(it.page)
                            }
                        },
                        selected,
                    )
                },
            ) {
                Remembering(screen) { Pages(ui) }
                BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
            }
        }
    }
}

/** Keeps what was typed and chosen on the pages behind this one, until they are left for good. */
@Composable
private fun Remembering(screen: Screen, content: @Composable () -> Unit) {
    val holder = rememberSaveableStateHolder()
    val pages = (screen.behind + screen.page).mapIndexed { depth, page -> "$depth $page" }
    val known = remember { mutableSetOf<String>() }
    LaunchedEffect(pages) {
        (known - pages.toSet()).forEach(holder::removeState)
        known.clear()
        known += pages
    }
    holder.SaveableStateProvider(pages.last(), content)
}

@Composable
private fun Pages(ui: Ui) {
    val screen = ui.screen
    val actions = ui.actions
    when (val page = screen.page) {
        Page.Opening -> AppScaffold("Yumitori", navigation = null) {
            Problem(ui)
            if (screen.problem == null) LoadingState("Opening")
        }
        Page.Name -> WelcomeScreen(ui)
        MainPage.Start -> StartScreen(ui)
        Page.Restore -> DetailScreen(ui, "Restore from a backup") { RestorePage(screen, actions) }
        Page.Dojo -> if (screen.isSetUp) DetailScreen(ui, "Choose a Dojo") { DojoPage(screen, actions) }
        else AppScaffold("Connect to a Dojo", navigation = null) {
            Problem(ui)
            DojoPage(screen, actions)
        }
        is Page.Relay -> DetailScreen(ui, "Choose a Soroban") { RelayPage(page.wallet, screen, actions) }

        Page.Home -> AccountsScreen(ui)
        MainPage.Activity -> ActivityScreen(ui)
        MainPage.PayNyms -> PayNymsScreen(ui)
        MainPage.Network -> NetworkScreen(ui)
        MainPage.Settings -> SettingsScreen(ui)

        Page.MyCard -> DetailScreen(ui, "My card") { MyCardPage(screen, actions) }
        Page.AddPerson -> DetailScreen(ui, "Add a person") { AddPersonPage(screen, actions) }
        is Page.Found -> DetailScreen(ui, "Add a person") { FoundPage(page.card, screen, actions) }
        Page.PayNym -> MyPayNymScreen(ui)
        is Page.Person -> PersonScreen(ui, page.card)

        Page.NewWallet -> CreateWalletScreen(ui)
        is Page.Session -> WithWallet(ui, page.id) { WalletScreen(ui, it) }
        is MainPage.Receive -> WithWallet(ui, page.id) { ReceiveScreen(ui, it) }
        is Page.NewPayment -> WithWallet(ui, page.id) { SendScreen(ui, it, page.draft) }
        is Page.Review -> WithWallet(ui, page.id) { ReviewScreen(ui, it, page.offer) }
        is Page.Payment -> WithWallet(ui, page.id) { session ->
            val payment = screen.payments[page.id]?.payments?.find { it.proposal.id == page.proposal }
            if (payment == null) Missing(ui) else PaymentScreen(ui, session, payment)
        }
        is MainPage.Transaction -> WithWallet(ui, page.id) { session ->
            val event = screen.payments[page.id]?.coins?.history?.find { it.txid == page.txid }
            if (event == null) Missing(ui) else TransactionScreen(ui, session, event)
        }
        is MainPage.Participants -> WithWallet(ui, page.id) { ParticipantsScreen(ui, it) }
        is MainPage.Details -> WithWallet(ui, page.id) { DetailsScreen(ui, it) }

        Page.Backup -> BackupScreen(ui)
        MainPage.Lock -> LockSettingsScreen(ui)
        MainPage.Dice -> DiceScreen(ui)
        Page.Licenses -> DetailScreen(ui, "Licenses") { LicensesPage(actions.open) }
        is Page.License -> DetailScreen(ui, "License") { LicensePage(page.index) }
        else -> Missing(ui)
    }
}

@Composable
private fun WithWallet(ui: Ui, id: SessionId, content: @Composable (CollaborationSession) -> Unit) {
    val session = ui.screen.sessions.find { it.id == id }
    if (session == null) Missing(ui) else content(session)
}

@Composable
private fun Missing(ui: Ui) = DetailScreen(ui, "Not found") {
    EmptyState(AppIcons.Info, "This is no longer here", "It was removed from this phone.")
}

/** A menu destination, with the menu and the network one tap away. */
@Composable
fun TopScreen(
    ui: Ui,
    title: String,
    isTitleShown: Boolean = true,
    isFeathered: Boolean = false,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    mainAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AppScaffold(
    title,
    navigation = { MenuButton(ui.openMenu) },
    isTitleShown = isTitleShown,
    isFeathered = isFeathered,
    header = header,
    mainAction = mainAction,
    actions = { NetworkIndicator(ui.screen.isConnected) { ui.open(MainPage.Network) } },
) {
    Problem(ui)
    content()
}

@Composable
fun DetailScreen(
    ui: Ui,
    title: String,
    onBack: () -> Unit = ui.actions.back,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    mainAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = AppScaffold(
    title,
    navigation = { IconAction(AppIcons.Back, "Back", onBack) },
    header = header,
    bottomBar = bottomBar,
    mainAction = mainAction,
) {
    Problem(ui)
    content()
}

@Composable
private fun Problem(ui: Ui) {
    ui.screen.problem?.let { StatusBanner("That didn't work", it, Tone.Error) }
}

/** Keeps the window out of screenshots, screen recordings and the recent apps list. */
@Composable
private fun SecureWindow(isSecure: Boolean) {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window, isSecure) {
        if (isSecure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
    }
}
