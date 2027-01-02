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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.phalanx.model.AmountFormat
import app.phalanx.model.MockQr
import app.phalanx.model.Sats
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.google.zxing.qrcode.encoder.Encoder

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
    val spoken = if (display.isHidden) "Amount hidden" else "$signed ${display.unit}"
    val text = buildAnnotatedString {
        if (display.isHidden) {
            append(HIDDEN_AMOUNT)
        } else {
            append(signed)
            withStyle(SpanStyle(fontSize = 0.7.em, color = AppColors.TextSecondary)) {
                append(" ${display.unit}")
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

/** [balance] is null while it isn't known. */
@Composable
fun BalanceHeader(label: String, balance: Sats?, pending: Sats, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 20.dp),
    horizontalAlignment = Alignment.CenterHorizontally,
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    if (balance != null) BitcoinAmount(balance, style = AppType.mainBalance) else UnknownAmount(AppType.mainBalance)
    Text(label, style = AppType.secondary, color = AppColors.TextSecondary, textAlign = TextAlign.Center)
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

@Composable
private fun UnknownAmount(style: TextStyle) =
    Text("—", Modifier.clearAndSetSemantics { contentDescription = "Balance not known yet" }, style = style, color = AppColors.TextSecondary)

/** A full address in groups of four, which is how people compare them. Never shortened. */
@Composable
fun BitcoinAddress(address: String, modifier: Modifier = Modifier, textAlign: TextAlign? = null) = Text(
    remember(address) { address.chunked(4).joinToString(" ") },
    modifier.clearAndSetSemantics { contentDescription = address },
    style = AppType.technical,
    color = AppColors.TextPrimary,
    textAlign = textAlign,
)

@Composable
fun WalletCard(
    name: String,
    /** Null while it isn't known. */
    balance: Sats?,
    pending: Sats,
    /** Who can spend: the approval rule of a shared account, or the type of a personal one. */
    policy: String,
    /** The people who share it. Empty for a personal account. */
    paymentCodes: List<String>,
    status: String,
    tone: Tone,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    /** Given and needed approvals of the payment that [status] is about. */
    approvals: Pair<Int, Int>? = null,
) = AmountRow(
    leading = { RowIcon(if (paymentCodes.isEmpty()) AppIcons.Wallet else AppIcons.People) },
    title = name,
    amount = { if (balance != null) BitcoinAmount(balance, style = AppType.rowBalance) else UnknownAmount(AppType.rowBalance) },
    details = {
        if (pending > Sats.Zero) PendingAmount(pending)
        StatusLabel("$policy · $status", tone)
        if (paymentCodes.isNotEmpty()) FlowRow(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            PepehashGroup(paymentCodes, 28.dp, Modifier.padding(top = 4.dp))
            approvals?.let { (given, needed) -> SmallArrows(given, needed) }
        }
    },
    modifier = modifier.clickable(onClick = onClick).padding(vertical = 8.dp),
)

@Composable
private fun RowIcon(icon: ImageVector) =
    Icon(icon, contentDescription = null, Modifier.padding(top = 1.dp).size(20.dp), tint = AppColors.TextPrimary)

/** A row that leads with a picture and ends in an amount, or drops the amount below when it's tight. */
@Composable
private fun AmountRow(
    leading: @Composable () -> Unit,
    title: String,
    amount: @Composable () -> Unit,
    details: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) = Row(modifier.fillMaxWidth().rowPadding(), verticalAlignment = Alignment.Top) {
    leading()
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
    val color = if (isIncoming) AppColors.Success else AppColors.TextPrimary
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(
                if (isIncoming) AppIcons.Incoming else AppIcons.Outgoing,
                contentDescription = if (isIncoming) "Received" else "Sent",
                tint = color,
            )
            Text(time, style = AppType.secondary, color = AppColors.TextSecondary)
        }
        Spacer(Modifier.width(24.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            BitcoinAmount(net, color = color, showPlus = true)
            if (label.isNotEmpty()) Text(label, style = AppType.body, color = AppColors.TextPrimary)
            StatusLabel(status, tone)
        }
    }
}

/** With [onSelect] the row is a checkbox. Without it, tapping opens the coin. */
@Composable
fun UtxoRow(
    label: String,
    amount: Sats,
    address: String?,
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
        leading = { RowIcon(AppIcons.Coins) },
        title = label.ifEmpty { "No label" },
        amount = { BitcoinAmount(amount) },
        details = {
            if (address != null) Text(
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
    initiator: String,
    initiatorCode: String,
    leaving: Sats,
    status: String,
    tone: Tone,
    onClick: () -> Unit,
) = AmountRow(
    leading = { Pepehash(initiatorCode, 40.dp) },
    title = label,
    amount = { BitcoinAmount(-leaving) },
    details = {
        Text("Started by $initiator", style = AppType.secondary, color = AppColors.TextSecondary)
        StatusLabel(status, tone)
    },
    modifier = Modifier.clickable(onClick = onClick),
)

@Composable
fun ParticipantRow(
    name: String,
    paymentCode: String,
    detail: String?,
    status: String,
    tone: Tone,
    onClick: (() -> Unit)? = null,
) = Row(
    (if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).fillMaxWidth().rowPadding(),
    verticalAlignment = Alignment.CenterVertically,
) {
    Pepehash(paymentCode, 40.dp)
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
fun PayNymRow(name: String, paymentCode: String, isVerified: Boolean, relation: String?, onClick: (() -> Unit)? = null) = ParticipantRow(
    name = name,
    paymentCode = paymentCode,
    detail = relation,
    status = if (isVerified) "Identity verified" else "Not verified",
    tone = if (isVerified) Tone.Success else Tone.Warning,
    onClick = onClick,
)

/** Draws a [MockQr] on white. It only stands in for a QR code and can't be scanned. */
@Composable
fun QrCodeView(seed: String, modifier: Modifier = Modifier) {
    val qr = remember(seed) { MockQr(seed) }
    Squares(MockQr.SIZE, "Sample QR code. It can't be scanned.", modifier, qr::isDark) {
        Text(
            "DEMO",
            Modifier.background(AppColors.White).padding(horizontal = 10.dp, vertical = 4.dp),
            style = AppType.mainBalance,
            color = AppColors.DeepBlue,
        )
    }
}

/** A real QR code of [text], for another phone to scan. */
@Composable
fun QrCode(text: String, description: String, modifier: Modifier = Modifier) {
    val matrix = remember(text) { Encoder.encode(text, ErrorCorrectionLevel.M).matrix }
    // Scanners need four light squares around it. The margin below adds about two.
    val cells = -2 until matrix.width + 2
    Squares(cells.count(), description, modifier, isDark = { row, column ->
        val x = column + cells.first
        val y = row + cells.first
        x in 0 until matrix.width && y in 0 until matrix.height && matrix[x, y] == 1.toByte()
    })
}

/** Dark squares on white. */
@Composable
private fun Squares(count: Int, description: String, modifier: Modifier, isDark: (row: Int, column: Int) -> Boolean, content: @Composable () -> Unit = {}) = Box(
    modifier.widthIn(max = 320.dp).fillMaxWidth().aspectRatio(1f)
        .background(AppColors.White).padding(16.dp)
        .clearAndSetSemantics { contentDescription = description },
    contentAlignment = Alignment.Center,
) {
    Canvas(Modifier.fillMaxSize()) {
        val cell = size.minDimension / count
        for (row in 0 until count) for (column in 0 until count) {
            if (isDark(row, column)) {
                // A hair of overlap keeps gaps from showing between cells.
                drawRect(AppColors.Ink, Offset(column * cell, row * cell), Size(cell + 0.5f, cell + 0.5f))
            }
        }
    }
    content()
}
