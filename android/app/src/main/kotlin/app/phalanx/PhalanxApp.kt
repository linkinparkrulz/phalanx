package app.phalanx

import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.AppShapes
import app.phalanx.designsystem.AppType
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.model.ActivityGroup
import app.phalanx.model.activity
import app.phalanx.ui.Screen
import app.phalanx.ui.Ui
import app.phalanx.ui.amountDisplay
import kotlinx.coroutines.launch

private class MenuEntry(val route: Route.TopLevel, val title: String, val icon: ImageVector)

private val menu = listOf(
    MenuEntry(Route.Wallets, "Accounts", AppIcons.Wallet),
    MenuEntry(Route.Activity, "Activity", AppIcons.Activity),
    MenuEntry(Route.PayNyms, "PayNyms", AppIcons.People),
    MenuEntry(Route.Network, "Network", AppIcons.Network),
    MenuEntry(Route.Settings, "Settings", AppIcons.Settings),
)

@Composable
fun PhalanxApp(viewModel: DemoViewModel = viewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val destination = entry?.destination

    val ui = Ui(
        state = state,
        now = System.currentTimeMillis(),
        act = viewModel::act,
        go = { nav.navigate(it) { launchSingleTop = true } },
        replace = { route ->
            nav.navigate(route) { destination?.id?.let { popUpTo(it) { inclusive = true } } }
        },
        restart = nav::restart,
        back = { nav.popBackStack() },
        openMenu = { scope.launch { drawer.open() } },
    )

    // The navigation graph is built once, so screens read the latest state through this holder.
    val currentUi = rememberUpdatedState(ui)

    SecureWindow(state.settings.blockScreenshots || destination.isSensitive())
    // Android can restore the open screen after ending the app, but the demo's data is gone.
    LaunchedEffect(state.isSetUp, destination) {
        if (!state.isSetUp && destination != null && !destination.isOnboarding()) {
            nav.restart(Route.Welcome)
        }
    }

    PhalanxTheme(amountDisplay(state)) {
        ModalNavigationDrawer(
            drawerState = drawer,
            gesturesEnabled = drawer.isOpen || menu.any { destination?.hasRoute(it.route::class) == true },
            drawerContent = {
                Menu(
                    selected = menu.find { destination?.hasRoute(it.route::class) == true },
                    actionCount = state.activity(ui.now).count { it.group == ActivityGroup.ActionRequired },
                    onSelect = {
                        scope.launch { drawer.close() }
                        if (it.route == Route.Wallets) nav.restart(it.route) else nav.openTopLevel(it.route)
                    },
                )
            },
        ) {
            NavHost(
                nav,
                startDestination = Route.Welcome,
                enterTransition = { fadeIn(tween(120)) },
                exitTransition = { fadeOut(tween(120)) },
            ) { screens(currentUi) }
            BackHandler(drawer.isOpen) { scope.launch { drawer.close() } }
        }
    }
}

@Composable
private fun Menu(selected: MenuEntry?, actionCount: Int, onSelect: (MenuEntry) -> Unit) =
    ModalDrawerSheet(drawerShape = AppShapes.dialog, drawerContainerColor = AppColors.Graphite) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text("Phalanx", Modifier.padding(16.dp), style = AppType.screenTitle, color = AppColors.TextPrimary)
            menu.forEach { item ->
                NavigationDrawerItem(
                    label = { Text(item.title, style = AppType.bodyMedium) },
                    selected = item == selected,
                    onClick = { onSelect(item) },
                    icon = { Icon(item.icon, contentDescription = null) },
                    badge = {
                        if (item.route == Route.Activity && actionCount > 0) {
                            Text("$actionCount to review", style = AppType.secondary)
                        }
                    },
                    shape = AppShapes.control,
                    colors = NavigationDrawerItemDefaults.colors(
                        selectedContainerColor = AppColors.SlateBlue,
                        unselectedContainerColor = AppColors.Graphite,
                    ),
                )
                Spacer(Modifier.height(4.dp))
            }
        }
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

private fun NavHostController.restart(route: Route) =
    navigate(route) { popUpTo(graph.id) { inclusive = true } }

/** Keeps the account list underneath, so Back from any menu destination returns to it. */
private fun NavHostController.openTopLevel(route: Route) =
    navigate(route) {
        popUpTo(Route.Wallets)
        launchSingleTop = true
    }

private fun NavDestination?.isSensitive() = this != null && (
    hasRoute<Route.EnterRecovery>() || hasRoute<Route.RecoveryWords>() ||
        hasRoute<Route.Passphrase>() || hasRoute<Route.Backup>()
    )

private fun NavDestination.isOnboarding() =
    hasRoute<Route.Welcome>() || hasRoute<Route.OnboardingNetwork>() || hasRoute<Route.RestoreWallet>() ||
        hasRoute<Route.SecureApp>() || hasRoute<Route.EnterRecovery>() || hasRoute<Route.RestoreSummary>() ||
        hasRoute<Route.RecoveryWords>() || hasRoute<Route.Passphrase>() || hasRoute<Route.ChooseDojo>()

private inline fun <reified T : Route> NavGraphBuilder.screen(ui: State<Ui>) =
    composable<T> { Screen(ui.value, it.toRoute<T>()) }

private fun NavGraphBuilder.screens(ui: State<Ui>) {
    screen<Route.Welcome>(ui)
    screen<Route.OnboardingNetwork>(ui)
    screen<Route.RestoreWallet>(ui)
    screen<Route.SecureApp>(ui)
    screen<Route.EnterRecovery>(ui)
    screen<Route.RestoreSummary>(ui)
    screen<Route.RecoveryWords>(ui)
    screen<Route.Passphrase>(ui)
    screen<Route.ChooseDojo>(ui)
    screen<Route.AccountsFound>(ui)
    screen<Route.ClaimPayNym>(ui)
    screen<Route.AddAccount>(ui)
    screen<Route.Backup>(ui)
    screen<Route.Wallets>(ui)
    screen<Route.Activity>(ui)
    screen<Route.PayNyms>(ui)
    screen<Route.Network>(ui)
    screen<Route.Settings>(ui)
    screen<Route.WalletDetail>(ui)
    screen<Route.WalletMembers>(ui)
    screen<Route.WalletInfo>(ui)
    screen<Route.WalletSetup>(ui)
    screen<Route.TransactionDetail>(ui)
    screen<Route.Receive>(ui)
    screen<Route.Send>(ui)
    screen<Route.CoinDetail>(ui)
    screen<Route.ProposalReview>(ui)
    screen<Route.ProposalTransaction>(ui)
    screen<Route.CreateWallet>(ui)
    screen<Route.JoinWallet>(ui)
    screen<Route.InvitationReview>(ui)
    screen<Route.MyPayNym>(ui)
    screen<Route.ContactDetail>(ui)
    screen<Route.DemoScenarios>(ui)
    screen<Route.Licenses>(ui)
}
