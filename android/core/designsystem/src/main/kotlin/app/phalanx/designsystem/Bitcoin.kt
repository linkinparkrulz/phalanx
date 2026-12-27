package app.phalanx.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.phalanx.model.AmountFormat
import app.phalanx.model.MockQr
import app.phalanx.model.Sats
import app.phalanx.model.Threshold

const val HIDDEN_AMOUNT = "••••••••"

/**
 * The only way the app shows an amount, so hiding balances covers the screen and screen readers
 * alike. The text shrinks to fit one line instead of cutting off digits.
 */
@Composable
fun BitcoinAmount(
    amount: Sats,
    modifier: Modifier = Modifier,
    style: TextStyle = AppType.amount,
    color: Color = AppColors.TextPrimary,
    showPlus: Boolean = false,
) {
    val display = LocalAmountDisplay.current
    val number = AmountFormat.format(amount, display.denomination)
    val signed = if (showPlus && amount > Sats.Zero) "+$number" else number
    val spoken = if (display.isHidden) "Amount hidden" else "$signed ${display.denomination.unit}"
    val text = buildAnnotatedString {
        if (display.isHidden) {
            append(HIDDEN_AMOUNT)
        } else {
            append(signed)
            withStyle(SpanStyle(fontSize = 0.7.em, color = AppColors.TextSecondary)) {
                append(" ${display.denomination.unit}")
            }
        }
    }
    BasicText(
        text,
        modifier.clearAndSetSemantics { contentDescription = spoken },
        style = style.copy(color = color),
        maxLines = 1,
        softWrap = false,
        autoSize = TextAutoSize.StepBased(minFontSize = 10.sp, maxFontSize = style.fontSize, stepSize = 1.sp),
    )
}

@Composable
fun BalanceHeader(label: String, balance: Sats, pending: Sats, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    Text(label, style = AppType.secondary, color = AppColors.TextSecondary)
    BitcoinAmount(balance, style = AppType.mainBalance)
    if (pending > Sats.Zero) PendingAmount(pending)
}

@Composable
fun PendingAmount(pending: Sats) = FlowRow(
    horizontalArrangement = Arrangement.spacedBy(6.dp),
    itemVerticalAlignment = Alignment.CenterVertically,
) {
    StatusLabel("Pending", Tone.Pending)
    BitcoinAmount(pending, style = AppType.technical, color = AppColors.TextSecondary, showPlus = true)
}

/** A full address in groups of four, which is how people compare them. Never shortened. */
@Composable
fun BitcoinAddress(address: String, modifier: Modifier = Modifier, color: Color = AppColors.TextPrimary) = Text(
    remember(address) { address.chunked(4).joinToString(" ") },
    modifier.clearAndSetSemantics { contentDescription = address },
    style = AppType.technical,
    color = color,
)

@Composable
fun ThresholdBadge(threshold: Threshold, modifier: Modifier = Modifier) = Text(
    threshold.label,
    modifier.background(AppColors.SlateBlue, AppShapes.control).padding(horizontal = 8.dp, vertical = 2.dp),
    style = AppType.technical,
    color = AppColors.TextPrimary,
)

@Composable
fun WalletCard(
    name: String,
    balance: Sats,
    pending: Sats,
    threshold: Threshold,
    status: String,
    tone: Tone,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) = AppCard(modifier) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(4.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            Text(name, Modifier.padding(end = 8.dp), style = AppType.walletName, color = AppColors.TextPrimary)
            ThresholdBadge(threshold)
        }
        BitcoinAmount(balance, style = AppType.walletBalance)
        if (pending > Sats.Zero) PendingAmount(pending)
        StatusLabel(status, tone)
    }
}

/** A row that leads with an icon and ends in an amount, or drops the amount below when it's tight. */
@Composable
private fun AmountRow(
    icon: ImageVector,
    iconColor: Color,
    title: String,
    amount: @Composable () -> Unit,
    details: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = Row(modifier.fillMaxWidth().rowPadding(), verticalAlignment = Alignment.Top) {
    Icon(icon, contentDescription = null, Modifier.padding(top = 1.dp).size(20.dp), tint = iconColor)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(title, Modifier.padding(end = 12.dp), style = AppType.bodyMedium, color = AppColors.TextPrimary)
            amount()
        }
        details()
    }
}

@Composable
fun TransactionRow(label: String, net: Sats, time: String, status: String, tone: Tone, onClick: () -> Unit) {
    val isIncoming = net > Sats.Zero
    AmountRow(
        icon = if (isIncoming) AppIcons.Receive else AppIcons.Send,
        iconColor = if (isIncoming) AppColors.Success else AppColors.TextSecondary,
        title = label.ifEmpty { if (isIncoming) "Received" else "Sent" },
        amount = {
            BitcoinAmount(net, color = if (isIncoming) AppColors.Success else AppColors.TextPrimary, showPlus = true)
        },
        details = {
            Text(time, style = AppType.secondary, color = AppColors.TextSecondary)
            StatusLabel(status, tone)
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

/** With [onSelect] the row is a checkbox. Without it, tapping opens the coin. */
@Composable
fun UtxoRow(
    label: String,
    amount: Sats,
    address: String,
    status: String,
    tone: Tone,
    isSelected: Boolean = false,
    onSelect: ((Boolean) -> Unit)? = null,
    isEnabled: Boolean = true,
    onClick: () -> Unit = {},
) = Row(
    if (onSelect != null) {
        Modifier.toggleable(isSelected, enabled = isEnabled, role = Role.Checkbox, onValueChange = onSelect)
    } else {
        Modifier.clickable(onClick = onClick)
    },
    verticalAlignment = Alignment.CenterVertically,
) {
    if (onSelect != null) {
        Checkbox(isSelected, onCheckedChange = null, Modifier.padding(start = 16.dp), enabled = isEnabled)
    }
    AmountRow(
        icon = AppIcons.Coins,
        iconColor = AppColors.ArcticBlue,
        title = label.ifEmpty { "No label" },
        amount = { BitcoinAmount(amount) },
        details = {
            Text(
                "${address.take(12)}…${address.takeLast(8)}",
                Modifier.clearAndSetSemantics { contentDescription = "Address ending ${address.takeLast(8)}" },
                style = AppType.technical,
                color = AppColors.TextSecondary,
            )
            StatusLabel(status, tone)
        },
    )
}

@Composable
fun ProposalCard(
    label: String,
    walletName: String,
    leaving: Sats,
    status: String,
    tone: Tone,
    onClick: () -> Unit,
) = AmountRow(
    icon = AppIcons.Document,
    iconColor = AppColors.ArcticBlue,
    title = label,
    amount = { BitcoinAmount(-leaving) },
    details = {
        Text(walletName, style = AppType.secondary, color = AppColors.TextSecondary)
        StatusLabel(status, tone)
    },
    modifier = Modifier.clickable(onClick = onClick),
)

@Composable
fun ParticipantRow(name: String, detail: String?, status: String, tone: Tone, onClick: (() -> Unit)? = null) = Row(
    (if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).fillMaxWidth().rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    Icon(AppIcons.Person, contentDescription = null, Modifier.size(24.dp), tint = AppColors.ArcticBlue)
    Spacer(Modifier.width(12.dp))
    Column(Modifier.weight(1f)) {
        RowText(name, detail)
        ParticipantStatus(status, tone)
    }
    if (onClick != null) {
        Icon(AppIcons.Forward, contentDescription = null, Modifier.size(20.dp), tint = AppColors.TextMuted)
    }
}

@Composable
fun ParticipantStatus(status: String, tone: Tone) = StatusLabel(status, tone, Modifier.padding(top = 2.dp))

@Composable
fun PayNymRow(name: String, isVerified: Boolean, relation: String, onClick: () -> Unit) = ParticipantRow(
    name = name,
    detail = relation,
    status = if (isVerified) "Identity verified" else "Not verified",
    tone = if (isVerified) Tone.Success else Tone.Warning,
    onClick = onClick,
)

/** Draws a [MockQr] on white. It only stands in for a QR code and can't be scanned. */
@Composable
fun QrCodeView(seed: String, modifier: Modifier = Modifier) {
    val qr = remember(seed) { MockQr(seed) }
    Box(
        modifier.widthIn(max = 260.dp).fillMaxWidth().aspectRatio(1f)
            .background(AppColors.White, AppShapes.card).padding(16.dp)
            .clearAndSetSemantics { contentDescription = "Sample QR code. It can't be scanned." },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val cell = size.minDimension / MockQr.SIZE
            for (row in 0 until MockQr.SIZE) for (column in 0 until MockQr.SIZE) {
                if (qr.isDark(row, column)) {
                    // A hair of overlap keeps gaps from showing between cells.
                    drawRect(AppColors.Midnight, Offset(column * cell, row * cell), Size(cell + 0.5f, cell + 0.5f))
                }
            }
        }
        Text(
            "DEMO",
            Modifier.background(AppColors.White).padding(horizontal = 10.dp, vertical = 4.dp),
            style = AppType.walletBalance,
            color = AppColors.DeepBlue,
        )
    }
}
