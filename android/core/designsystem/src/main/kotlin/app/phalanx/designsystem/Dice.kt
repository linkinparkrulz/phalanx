package app.phalanx.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

private val DieIvory = Color(0xFFECE9E1)
private val DieInk = Color(0xFF15161B)
private val DieRed = Color(0xFFCC1111)

/** Where the pips sit on a grid of three by three. */
private val pips = listOf(
    listOf(1 to 1),
    listOf(0 to 0, 2 to 2),
    listOf(0 to 0, 1 to 1, 2 to 2),
    listOf(0 to 0, 2 to 0, 0 to 2, 2 to 2),
    listOf(0 to 0, 2 to 0, 1 to 1, 0 to 2, 2 to 2),
    listOf(0 to 0, 2 to 0, 0 to 1, 2 to 1, 0 to 2, 2 to 2),
)

/** One face of a die, as Ashigaru Desktop draws it: the one is a red disc, like on Japanese dice. */
@Composable
fun DieFace(value: Int, modifier: Modifier = Modifier) = Canvas(modifier) {
    val side = size.minDimension
    drawRoundRect(DieIvory, cornerRadius = CornerRadius(side * 0.18f))
    val step = side * 0.23f
    val radius = side * if (value == 1) 0.2f else 0.09f
    pips[value - 1].forEach { (x, y) ->
        drawCircle(if (value == 1) DieRed else DieInk, radius, center + Offset((x - 1) * step, (y - 1) * step))
    }
}

/** The dice entered so far. Tapping one selects it, so a mistake can be put right. */
@Composable
fun DiceSlots(dice: List<Int?>, selected: Int, onSelect: (Int) -> Unit) = Row(
    Modifier.widthIn(max = 360.dp).fillMaxWidth(),
    horizontalArrangement = Arrangement.spacedBy(8.dp),
) {
    dice.forEachIndexed { index, value ->
        val isSelected = index == selected
        Box(
            Modifier.weight(1f).aspectRatio(1f)
                .border(
                    if (isSelected) 2.dp else 1.dp,
                    if (isSelected) AppColors.ArcticBlue else AppColors.Outline,
                    AppShapes.dialog,
                )
                .selectable(isSelected, role = Role.RadioButton) { onSelect(index) }
                .semantics { contentDescription = "Die ${index + 1}: ${value ?: "empty"}" }
                .padding(6.dp),
        ) {
            if (value != null) DieFace(value, Modifier.fillMaxSize())
        }
    }
}

/** Six faces to tap in place of a keyboard, so no keyboard app sees the rolls. */
@Composable
fun DicePad(onRoll: (Int) -> Unit) = Column(
    Modifier.widthIn(max = 360.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    (1..6).chunked(3).forEach { row ->
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { value ->
                OutlinedButton(
                    { onRoll(value) },
                    Modifier.weight(1f).height(68.dp).semantics { contentDescription = "Enter $value" },
                    shape = AppShapes.control,
                    border = BorderStroke(1.dp, AppColors.Divider),
                ) { DieFace(value, Modifier.size(40.dp)) }
            }
        }
    }
}

/** A word of a passphrase beside the dice that chose it, to check against the table. */
@Composable
fun DiceWordCard(number: Int, dice: List<Int>, word: String, modifier: Modifier = Modifier, dieSize: Dp = 22.dp) = Column(
    modifier.background(AppColors.Charcoal, AppShapes.card).border(1.dp, AppColors.Divider, AppShapes.card).padding(12.dp)
        .clearAndSetSemantics { contentDescription = "Word $number: $word. Dice ${dice.joinToString(" ")}" },
    verticalArrangement = Arrangement.spacedBy(6.dp),
) {
    Text("Word $number", style = AppType.secondary, color = AppColors.TextSecondary)
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { dice.forEach { DieFace(it, Modifier.size(dieSize)) } }
    Text(word, style = AppType.amount, color = AppColors.TextPrimary)
}
