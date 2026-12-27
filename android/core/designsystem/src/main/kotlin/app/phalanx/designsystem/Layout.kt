package app.phalanx.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.phalanx.model.BitcoinNetwork

const val DEMO_NOTICE = "Demo — no real funds"

enum class Tone(val color: Color, val icon: ImageVector) {
    Neutral(AppColors.TextSecondary, AppIcons.Clock),
    Pending(AppColors.Warning, AppIcons.Clock),
    Info(AppColors.Information, AppIcons.Info),
    Success(AppColors.Success, AppIcons.Check),
    Warning(AppColors.Warning, AppIcons.Warning),
    Error(AppColors.Error, AppIcons.Warning),
}

/** The frame around every screen. The demo notice is part of it, so no screen can leave it out. */
@Composable
fun AppScaffold(
    title: String,
    navigationIcon: ImageVector,
    navigationLabel: String,
    onNavigation: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = Surface(Modifier.fillMaxSize(), color = AppColors.Midnight) {
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        AppTopBar(title, navigationIcon, navigationLabel, onNavigation, actions)
        DemoNotice()
        Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        }
    }
}

@Composable
fun AppTopBar(
    title: String,
    navigationIcon: ImageVector,
    navigationLabel: String,
    onNavigation: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
) = Row(
    Modifier.fillMaxWidth().background(AppColors.DarkGunmetal).heightIn(min = 56.dp).padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    IconAction(navigationIcon, navigationLabel, onNavigation)
    Text(
        title,
        Modifier.weight(1f).padding(horizontal = 4.dp, vertical = 8.dp).semantics { heading() },
        style = AppType.screenTitle,
        color = AppColors.TextPrimary,
        maxLines = 3,
        overflow = TextOverflow.Ellipsis,
    )
    actions()
}

@Composable
private fun DemoNotice() = Text(
    if (LocalAmountDisplay.current.network == BitcoinNetwork.Testnet) "$DEMO_NOTICE · Testnet" else DEMO_NOTICE,
    Modifier.fillMaxWidth().background(AppColors.SlateBlue).padding(horizontal = 16.dp, vertical = 4.dp),
    style = AppType.section,
    color = AppColors.TextPrimary,
    textAlign = TextAlign.Center,
)

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = AppColors.TextPrimary) =
    IconButton(onClick, Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label, tint = tint)
    }

@Composable
fun NetworkIndicator(isOnline: Boolean, onClick: () -> Unit) = IconAction(
    if (isOnline) AppIcons.Network else AppIcons.Offline,
    if (isOnline) "Network: connected" else "Network: offline",
    onClick,
    if (isOnline) AppColors.Success else AppColors.Warning,
)

@Composable
fun Section(
    title: String,
    modifier: Modifier = Modifier,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fillMaxWidth().padding(top = 8.dp)) {
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            title,
            Modifier.weight(1f).semantics { heading() },
            style = AppType.section,
            color = AppColors.TextSecondary,
        )
        action?.invoke()
    }
    AppCard(content = content)
}

@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    color: Color = AppColors.Gunmetal,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(
    modifier.fillMaxWidth(),
    shape = AppShapes.card,
    color = color,
    contentColor = AppColors.TextPrimary,
    border = BorderStroke(1.dp, AppColors.Steel),
) { Column(content = content) }

@Composable
fun RowDivider() = HorizontalDivider(thickness = 1.dp, color = AppColors.Steel)

/** Puts a divider between rows, but not after the last one. */
@Composable
fun <T> DividedRows(items: List<T>, row: @Composable (T) -> Unit) = items.forEachIndexed { index, item ->
    if (index > 0) RowDivider()
    row(item)
}

internal fun Modifier.rowPadding() = heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 10.dp)

@Composable
internal fun RowText(title: String, detail: String?, modifier: Modifier = Modifier) = Column(modifier) {
    Text(title, style = AppType.bodyMedium, color = AppColors.TextPrimary)
    if (!detail.isNullOrEmpty()) {
        Text(detail, style = AppType.secondary, color = AppColors.TextSecondary)
    }
}

@Composable
fun NavigationRow(
    title: String,
    detail: String? = null,
    icon: ImageVector? = null,
    onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth().clickable(onClick = onClick).rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (icon != null) {
        Icon(icon, contentDescription = null, Modifier.size(24.dp), tint = AppColors.ArcticBlue)
        Spacer(Modifier.width(12.dp))
    }
    RowText(title, detail, Modifier.weight(1f))
    Icon(AppIcons.Forward, contentDescription = null, Modifier.size(20.dp), tint = AppColors.TextMuted)
}

/** A label above its value. Stacking them keeps long values readable at large text sizes. */
@Composable
fun DetailRow(label: String, content: @Composable () -> Unit) = Column(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 10.dp),
    verticalArrangement = Arrangement.spacedBy(2.dp),
) {
    Text(label, style = AppType.secondary, color = AppColors.TextSecondary)
    content()
}

@Composable
fun DetailRow(label: String, value: String, technical: Boolean = false) = DetailRow(label) {
    Text(value, style = if (technical) AppType.technical else AppType.body, color = AppColors.TextPrimary)
}

/** A status is always an icon with words. The colour only repeats what they say. */
@Composable
fun StatusLabel(text: String, tone: Tone, modifier: Modifier = Modifier) =
    Row(modifier, verticalAlignment = Alignment.Top) {
        Icon(tone.icon, contentDescription = null, Modifier.padding(top = 2.dp).size(16.dp), tint = tone.color)
        Spacer(Modifier.width(6.dp))
        Text(text, style = AppType.secondary, color = AppColors.TextSecondary)
    }

@Composable
fun StatusBanner(
    title: String,
    text: String?,
    tone: Tone,
    modifier: Modifier = Modifier,
    action: String? = null,
    onAction: () -> Unit = {},
) = Surface(
    modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite },
    shape = AppShapes.card,
    color = AppColors.DarkGunmetal,
    border = BorderStroke(1.dp, tone.color),
) {
    Row(Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (action == null) 12.dp else 0.dp)) {
        Icon(tone.icon, contentDescription = null, Modifier.size(20.dp), tint = tone.color)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = AppType.bodyMedium, color = AppColors.TextPrimary)
            if (text != null) Text(text, style = AppType.secondary, color = AppColors.TextSecondary)
            if (action != null) {
                Box(Modifier.heightIn(min = 48.dp).clickable(onClick = onAction), Alignment.CenterStart) {
                    Text(action, style = AppType.button, color = AppColors.IceBlue)
                }
            }
        }
    }
}

@Composable
fun EmptyState(icon: ImageVector, title: String, text: String, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(vertical = 32.dp, horizontal = 16.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    Icon(icon, contentDescription = null, Modifier.size(32.dp), tint = AppColors.TextMuted)
    Text(title, style = AppType.walletName, color = AppColors.TextPrimary, textAlign = TextAlign.Center)
    Text(text, style = AppType.body, color = AppColors.TextSecondary, textAlign = TextAlign.Center)
}

@Composable
fun LoadingState(text: String, modifier: Modifier = Modifier) = Row(
    modifier.fillMaxWidth().semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.padding(16.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    CircularProgressIndicator(Modifier.size(20.dp), color = AppColors.ArcticBlue, strokeWidth = 2.dp)
    Spacer(Modifier.width(12.dp))
    Text(text, style = AppType.body, color = AppColors.TextSecondary)
}

@Composable
fun BodyText(text: String, modifier: Modifier = Modifier, color: Color = AppColors.TextSecondary) =
    Text(text, modifier, style = AppType.body, color = color)
