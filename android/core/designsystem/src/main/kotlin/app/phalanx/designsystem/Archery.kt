package app.phalanx.designsystem

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The archer's height for each dp of its width. */
private const val ARCHER_RATIO = 918f / 442f

/** [modifier] places its top. What doesn't fit below that is cut off by whatever clips it. */
@Composable
internal fun Archer(height: Dp, modifier: Modifier = Modifier) =
    Image(painterResource(R.drawable.archer), contentDescription = null, modifier.wrapContentSize(Alignment.TopStart, unbounded = true).requiredSize(height / ARCHER_RATIO, height))

private fun shape(vararg points: Pair<Float, Float>, unit: Float) = Path().apply {
    points.forEachIndexed { index, (x, y) -> if (index == 0) moveTo(x * unit, y * unit) else lineTo(x * unit, y * unit) }
    close()
}

/** An arrow that points right, from [start] on the line that is its middle. Without [hasHead] its tip is inside something. */
private fun DrawScope.arrow(start: Offset, length: Float, height: Float, color: Color, hasHead: Boolean = true) = translate(start.x, start.y) {
    val unit = height / 14
    val end = length / unit
    drawPath(shape(5f to -.9f, end - (if (hasHead) 9 else 0) to -.9f, end - (if (hasHead) 9 else 0) to .9f, 5f to .9f, unit = unit), color)
    drawPath(shape(9f to -1.4f, 4f to -6.2f, 20f to -6.2f, 25f to -1.4f, unit = unit), color)
    drawPath(shape(9f to 1.4f, 4f to 6.2f, 20f to 6.2f, 25f to 1.4f, unit = unit), color)
    if (hasHead) drawPath(shape(end to 0f, end - 15 to -5f, end - 11 to 0f, end - 15 to 5f, unit = unit), color)
}

@Composable
private fun Arrow(isGiven: Boolean, height: Dp, modifier: Modifier) = Canvas(modifier.height(height)) {
    arrow(Offset(0f, size.height / 2), size.width, size.height, if (isGiven) AppColors.ArcticBlue else AppColors.Outline)
}

/** One person's approval. [status] says the same as the arrow's colour. */
class ArrowApproval(val name: String, val isGiven: Boolean, val status: String, val tone: Tone)

/** One arrow for each approval that a payment needs. It is blue once the approval is given. */
@Composable
fun ApprovalArrows(approvals: List<ArrowApproval>, summary: String, modifier: Modifier = Modifier) = Column(
    modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(8.dp),
) {
    val isLarge = LocalDensity.current.fontScale > 1.3f
    for (approval in approvals) {
        val name = @Composable { nameModifier: Modifier ->
            Text(approval.name, nameModifier, style = AppType.section, color = AppColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (isLarge) {
            Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                name(Modifier)
                Arrow(approval.isGiven, 14.dp, Modifier.fillMaxWidth())
                StatusLabel(approval.status, approval.tone)
            }
        } else {
            Row(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}, Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                name(Modifier.width(64.dp))
                Arrow(approval.isGiven, 14.dp, Modifier.weight(1f))
                StatusLabel(approval.status, approval.tone, Modifier.width(92.dp))
            }
        }
    }
    Text(summary, Modifier.fillMaxWidth(), style = AppType.secondary, color = AppColors.TextSecondary, textAlign = TextAlign.Center)
}

/** How far a payment is, in a list. */
@Composable
fun SmallArrows(given: Int, needed: Int) = Row(
    Modifier.clearAndSetSemantics { contentDescription = "$given of $needed approvals" },
    Arrangement.spacedBy(6.dp),
    Alignment.CenterVertically,
) {
    repeat(needed) { Arrow(it < given, 9.dp, Modifier.width(if (needed > 3) 26.dp else 34.dp)) }
    Text("$given of $needed", style = AppType.secondary, color = AppColors.TextPrimary)
}

/** Rings as on a Japanese practice target, from the outside in. */
private fun DrawScope.target(center: Offset, radius: Float) =
    listOf(1f, .88f, .70f, .52f, .34f, .18f).forEachIndexed { index, part ->
        drawCircle(if (index % 2 == 0) AppColors.Ink else AppColors.TextPrimary, radius * part, center)
    }

private const val PICTURE_WIDTH = 390f
private const val PICTURE_HEIGHT = 180f

/** A payment that was sent: on its way while it waits for a block, and in the target once it is in one. Words have to stand beside it. */
@Composable
fun ShotPicture(arrows: Int, isInBlock: Boolean) = Box(
    Modifier.fillMaxWidth().height(PICTURE_HEIGHT.dp).background(AppColors.LogoBlue).clipToBounds(),
    contentAlignment = Alignment.Center,
) {
    // Android ends it at once for people who turned animations off.
    val flight = remember(isInBlock) { Animatable(0f) }
    LaunchedEffect(flight) { flight.animateTo(1f, tween(700, easing = FastOutSlowInEasing)) }
    Box(Modifier.requiredSize(PICTURE_WIDTH.dp, PICTURE_HEIGHT.dp)) {
        if (!isInBlock) Archer(241.dp, Modifier.offset(24.dp, 14.dp))
        Canvas(Modifier.fillMaxSize()) {
            val unit = 1.dp.toPx()
            val height = 12 * unit
            val middle = (arrows - 1) / 2f
            if (isInBlock) {
                val center = Offset(288 * unit, 90 * unit)
                target(center, 68 * unit)
                repeat(arrows) { index ->
                    // The first one is nearest to the middle, and the rest stand around it.
                    val tip = center + Offset(((index + 1) / 2) * 5 * unit, (if (index % 2 == 1) 1 else -1) * ((index + 1) / 2) * 27 * unit)
                    rotate(-22f, tip) { arrow(tip - Offset((134 + 90 * (1 - flight.value)) * unit, 0f), 134 * unit, 18 * unit, AppColors.Ink, hasHead = false) }
                }
            } else {
                target(Offset(332 * unit, 54 * unit), 32 * unit)
                repeat(arrows) { index ->
                    val start = Offset((170 - (index % 2) * 12) * unit, (82 + (index - middle) * 24) * unit)
                    val back = Offset(70 * unit, 0f) * (1 - flight.value)
                    rotate(-12f, start) { arrow(start - back, 92 * unit, height, AppColors.Ink.copy(alpha = flight.value)) }
                }
            }
        }
    }
}

/** The arrow feathers of old Japanese cloth, hardly lighter than the header that they are on. */
fun Modifier.feathers() = drawBehind {
    val unit = 1.dp.toPx()
    // Each column holds feathers pointing the other way from its neighbours.
    val down = listOf(shape(0f to 0f, 12f to 9f, 12f to 37f, 0f to 28f, unit = unit), shape(25f to 0f, 13f to 9f, 13f to 37f, 25f to 28f, unit = unit))
    val up = listOf(shape(26f to 9f, 38f to 0f, 38f to -28f, 26f to -19f, unit = unit), shape(51f to 9f, 39f to 0f, 39f to -28f, 51f to -19f, unit = unit))
    clipRect {
        for (column in 0..(size.width / (52 * unit)).toInt()) for (row in 0..(size.height / (56 * unit)).toInt() + 1) {
            translate(column * 52 * unit, row * 56 * unit) { (down + up).forEach { drawPath(it, AppColors.Feather) } }
        }
    }
}
