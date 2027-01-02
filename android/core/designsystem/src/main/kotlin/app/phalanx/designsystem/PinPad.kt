package app.phalanx.designsystem

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp

/** How many digits are entered, but never which. */
@Composable
fun PinDots(entered: Int, count: Int) = Row(
    Modifier.clearAndSetSemantics {
        contentDescription = "$entered of $count digits entered"
        liveRegion = LiveRegionMode.Polite
    },
    horizontalArrangement = Arrangement.spacedBy(16.dp),
) {
    repeat(count) {
        val dot = Modifier.size(14.dp)
        Box(if (it < entered) dot.background(AppColors.ArcticBlue, CircleShape) else dot.border(1.dp, AppColors.Outline, CircleShape))
    }
}

/** Ten digits to tap in place of a keyboard, so no keyboard app sees the PIN. */
@Composable
fun PinPad(enabled: Boolean, onDigit: (Char) -> Unit, onDelete: () -> Unit) = Column(
    Modifier.widthIn(max = 320.dp).fillMaxWidth(),
    verticalArrangement = Arrangement.spacedBy(4.dp),
) {
    for (row in listOf("123", "456", "789", " 0<")) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            for (key in row) {
                val size = Modifier.weight(1f).heightIn(min = 60.dp)
                when (key) {
                    ' ' -> Spacer(size)
                    '<' -> TextButton(onDelete, size, enabled, AppShapes.control) { Icon(AppIcons.Backspace, contentDescription = "Delete", tint = AppColors.TextSecondary) }
                    else -> TextButton({ onDigit(key) }, size, enabled, AppShapes.control) {
                        Text("$key", style = AppType.mainBalance, color = if (enabled) AppColors.TextPrimary else AppColors.TextDisabled)
                    }
                }
            }
        }
    }
}
