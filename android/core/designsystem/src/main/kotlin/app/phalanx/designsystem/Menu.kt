package app.phalanx.designsystem

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.NavigationDrawerItemDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

class MenuItem(val title: String, val icon: ImageVector, val badge: String? = null, val onSelect: () -> Unit)

/** What the logo opens. */
@Composable
fun AppMenu(items: List<MenuItem>, selectedIndex: Int) =
    ModalDrawerSheet(drawerShape = AppShapes.dialog, drawerContainerColor = AppColors.Graphite) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(12.dp)) {
            Text("Yumitori", Modifier.padding(16.dp), style = AppType.screenTitle, color = AppColors.TextPrimary)
            items.forEachIndexed { index, item ->
                NavigationDrawerItem(
                    label = { Text(item.title, style = AppType.bodyMedium) },
                    selected = index == selectedIndex,
                    onClick = item.onSelect,
                    icon = { Icon(item.icon, contentDescription = null) },
                    badge = { if (item.badge != null) Text(item.badge, style = AppType.secondary) },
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
