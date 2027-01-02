package app.phalanx.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.phalanx.model.BitcoinNetwork

const val DEMO_NOTICE = "Demo — no real funds"

internal val LocalNotice = staticCompositionLocalOf { DEMO_NOTICE }

enum class Tone(val color: Color, val icon: ImageVector) {
    Neutral(AppColors.TextSecondary, AppIcons.Clock),
    Pending(AppColors.Warning, AppIcons.Clock),
    Info(AppColors.Information, AppIcons.Info),
    Success(AppColors.Success, AppIcons.Check),
    Warning(AppColors.Warning, AppIcons.Warning),
    Error(AppColors.Error, AppIcons.Warning),
}

private val gutter = 16.dp

/**
 * The frame around every screen: a dark header over a lighter body of full-width rows. The demo
 * notice is part of it, so no screen can leave it out.
 *
 * [mainAction] stays in reach below the scrolling part, except at large type, where it would leave
 * too little room and moves to the end of the content.
 */
@Composable
fun AppScaffold(
    title: String,
    navigation: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    isTitleShown: Boolean = true,
    /** Off for a screen that has nothing to put in it, and names itself. */
    hasTopBar: Boolean = true,
    /** Puts the feather pattern behind the top bar and the header. */
    isFeathered: Boolean = false,
    header: (@Composable ColumnScope.() -> Unit)? = null,
    bottomBar: (@Composable () -> Unit)? = null,
    mainAction: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Surface(Modifier.fillMaxSize(), color = AppColors.Charcoal) {
    val isMainActionPinned = LocalDensity.current.fontScale <= 1.3f
    Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing)) {
        DemoNotice()
        if (hasTopBar) AppTopBar(title, navigation, actions, isTitleShown, if (isFeathered) Modifier.feathers() else Modifier)
        Column(Modifier.weight(1f).fillMaxWidth().background(AppColors.Grey), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (header != null) {
                    Column(
                        Modifier.fillMaxWidth().background(AppColors.Charcoal).then(if (isFeathered) Modifier.feathers() else Modifier),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        content = header,
                    )
                }
                Column(
                    Modifier.widthIn(max = 600.dp).fillMaxWidth()
                        .padding(start = gutter, end = gutter, top = if (header == null) 16.dp else 0.dp, bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    content()
                    if (!isMainActionPinned) mainAction?.invoke()
                }
            }
            if (mainAction != null && isMainActionPinned) {
                Box(Modifier.widthIn(max = 600.dp).padding(horizontal = gutter, vertical = 12.dp)) { mainAction() }
            }
        }
        bottomBar?.invoke()
    }
}

@Composable
fun AppTopBar(
    title: String,
    navigation: (@Composable () -> Unit)?,
    actions: @Composable RowScope.() -> Unit = {},
    isTitleShown: Boolean = true,
    background: Modifier = Modifier,
) = Row(
    Modifier.fillMaxWidth().background(AppColors.Charcoal).then(background).heightIn(min = 56.dp).padding(horizontal = 4.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    navigation?.invoke()
    if (isTitleShown) {
        Text(
            title,
            Modifier.weight(1f).padding(start = if (navigation == null) 12.dp else 8.dp, top = 8.dp, end = 8.dp, bottom = 8.dp)
                .semantics { heading() },
            style = AppType.screenTitle,
            color = AppColors.TextPrimary,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    } else {
        // Screen readers still hear which screen this is.
        Spacer(Modifier.weight(1f).height(48.dp).semantics { contentDescription = title; heading() })
    }
    actions()
}

@Composable
private fun DemoNotice() = Text(
    LocalNotice.current + if (LocalAmountDisplay.current.network == BitcoinNetwork.Testnet) " · Testnet" else "",
    Modifier.fillMaxWidth().background(AppColors.SlateBlue).padding(horizontal = 16.dp, vertical = 2.dp),
    style = AppType.secondary,
    color = AppColors.TextPrimary,
    textAlign = TextAlign.Center,
)

@Composable
fun IconAction(icon: ImageVector, label: String, onClick: () -> Unit, tint: Color = AppColors.TextPrimary) =
    IconButton(onClick, Modifier.size(48.dp)) {
        Icon(icon, contentDescription = label, tint = tint)
    }

/** The logo opens the menu, as it does in Sentinel. */
@Composable
fun MenuButton(onClick: () -> Unit) = IconButton(onClick, Modifier.size(48.dp)) {
    Image(painterResource(R.drawable.logo), "Open menu", Modifier.size(36.dp))
}

/** The icon changes along with the dot, so the colour isn't the only sign. */
@Composable
fun NetworkIndicator(isOnline: Boolean, onClick: () -> Unit) = Box {
    IconAction(
        if (isOnline) AppIcons.Network else AppIcons.Offline,
        if (isOnline) "Network: connected" else "Network: offline",
        onClick,
    )
    StatusDot(isOnline, Modifier.align(Alignment.TopEnd).padding(top = 9.dp, end = 9.dp).size(9.dp))
}

@Composable
private fun StatusDot(isOn: Boolean, modifier: Modifier) =
    Box(modifier.background(if (isOn) AppColors.Success else AppColors.Warning, CircleShape))

class TabItem(val title: String, val onSelect: () -> Unit)

@Composable
fun AppTabs(items: List<TabItem>, selectedIndex: Int) = Row(
    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 4.dp).selectableGroup(),
) {
    items.forEachIndexed { index, item ->
        val isSelected = index == selectedIndex
        Box(
            Modifier.selectable(isSelected, role = Role.Tab, onClick = item.onSelect).heightIn(min = 48.dp)
                .padding(horizontal = 12.dp).edgeLine(isSelected, AppColors.ArcticBlue, atTop = false),
            contentAlignment = Alignment.Center,
        ) {
            Text(item.title, style = AppType.bodyMedium, color = if (isSelected) AppColors.IceBlue else AppColors.TextPrimary)
        }
    }
}

class BarItem(val title: String, val icon: ImageVector, val onSelect: () -> Unit)

@Composable
fun AppBottomBar(items: List<BarItem>, selectedIndex: Int) =
    Row(Modifier.fillMaxWidth().background(AppColors.Charcoal).selectableGroup()) {
        items.forEachIndexed { index, item ->
            val isSelected = index == selectedIndex
            val color = if (isSelected) AppColors.TextPrimary else AppColors.TextMuted
            Column(
                Modifier.weight(1f).selectable(isSelected, role = Role.Tab, onClick = item.onSelect)
                    .edgeLine(isSelected, AppColors.IceBlue, atTop = true).padding(vertical = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(item.icon, contentDescription = null, tint = color)
                Text(item.title, style = AppType.secondary, color = color)
            }
        }
    }

private fun Modifier.edgeLine(isVisible: Boolean, color: Color, atTop: Boolean) = drawBehind {
    if (isVisible) {
        val thickness = 2.dp.toPx()
        drawRect(color, Offset(0f, if (atTop) 0f else size.height - thickness), Size(size.width, thickness))
    }
}

/** A titled group of rows. */
@Composable
fun Section(
    title: String,
    modifier: Modifier = Modifier,
    color: Color = AppColors.ArcticBlue,
    /** Shown at the far side of the title, or below it when both don't fit. */
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fillMaxWidth()) {
    FlowRow(
        Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        Text(title, Modifier.semantics { heading() }, style = AppType.section, color = color)
        trailing?.invoke()
    }
    AppCard(content = content)
}

/** Rows that reach both edges of the screen, closed off by a line above and below. */
@Composable
fun AppCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) = Column(modifier.fullBleed()) {
    RowDivider()
    content()
    RowDivider()
}

/** Cancels the page's side margins. */
private fun Modifier.fullBleed() = layout { measurable, constraints ->
    val margin = gutter.roundToPx()
    val width = constraints.maxWidth + 2 * margin
    val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
    layout(constraints.maxWidth, placeable.height) { placeable.place(-margin, 0) }
}

@Composable
fun RowDivider() = HorizontalDivider(thickness = 1.dp, color = AppColors.Divider)

/** Puts a divider between rows, but not after the last one. */
@Composable
fun <T> DividedRows(items: List<T>, row: @Composable (T) -> Unit) = items.forEachIndexed { index, item ->
    if (index > 0) RowDivider()
    row(item)
}

/** A heading with one action at its far side. */
@Composable
fun TitleRow(title: String, action: String, onAction: () -> Unit) = FlowRow(
    Modifier.fillMaxWidth(),
    horizontalArrangement = Arrangement.SpaceBetween,
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    Text(title, Modifier.semantics { heading() }, style = AppType.bodyMedium, color = AppColors.TextPrimary)
    LinkButton(action, onAction)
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
    /** Shows a person in place of the icon. */
    paymentCode: String? = null,
    /** Shows anything else in place of the icon. */
    leading: (@Composable () -> Unit)? = null,
    /** Set for a row that opens more below it, instead of another screen. */
    isOpen: Boolean? = null,
    onClick: () -> Unit,
) = Row(
    Modifier.fillMaxWidth()
        .semantics { if (isOpen != null) stateDescription = if (isOpen) "Open" else "Closed" }
        .clickable(onClick = onClick).rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    if (leading != null) {
        leading()
        Spacer(Modifier.width(12.dp))
    } else if (paymentCode != null) {
        Pepehash(paymentCode, 40.dp)
        Spacer(Modifier.width(12.dp))
    } else if (icon != null) {
        Icon(icon, contentDescription = null, Modifier.size(24.dp), tint = AppColors.TextPrimary)
        Spacer(Modifier.width(12.dp))
    }
    RowText(title, detail, Modifier.weight(1f))
    Icon(
        if (isOpen == null) AppIcons.Forward else AppIcons.Down,
        contentDescription = null,
        Modifier.size(20.dp).rotate(if (isOpen == true) 180f else 0f),
        tint = AppColors.TextMuted,
    )
}

/** A label with its value at the far side, or below it when both don't fit on one line. */
@Composable
fun DetailRow(label: String, content: @Composable () -> Unit) = FlowRow(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(horizontal = 16.dp, vertical = 14.dp),
    horizontalArrangement = Arrangement.SpaceBetween,
    verticalArrangement = Arrangement.spacedBy(4.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    Text(label, Modifier.padding(end = 16.dp), style = AppType.body, color = AppColors.TextPrimary)
    content()
}

@Composable
fun DetailRow(label: String, value: String, technical: Boolean = false) = DetailRow(label) {
    Text(value, style = if (technical) AppType.technical else AppType.body, color = AppColors.TextSecondary)
}

/** A service with a dot for its state. The words say the same as the dot. */
@Composable
fun ServiceRow(name: String, detail: String, isOn: Boolean) = Row(
    Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    StatusDot(isOn, Modifier.size(16.dp))
    Spacer(Modifier.width(16.dp))
    RowText(name, detail, Modifier.weight(1f))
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
) = Row(
    modifier.fullBleed().background(AppColors.LightGrey).semantics { liveRegion = LiveRegionMode.Polite }
        .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = if (action == null) 12.dp else 0.dp),
) {
    Icon(tone.icon, contentDescription = null, Modifier.size(20.dp), tint = tone.color)
    Spacer(Modifier.width(16.dp))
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
