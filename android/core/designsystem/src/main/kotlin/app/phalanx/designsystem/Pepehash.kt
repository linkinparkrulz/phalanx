package app.phalanx.designsystem

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.phalanx.model.MockPepehash
import app.phalanx.model.MockPepehash.Eyes
import app.phalanx.model.MockPepehash.Headwear
import app.phalanx.model.MockPepehash.Mouth

/**
 * The picture that goes with a payment code. It always sits next to a name, so screen readers skip
 * it. It is the directory's own where [LocalPayNymPictures] gives one, and otherwise a drawing that stands in for it.
 */
@Composable
fun Pepehash(paymentCode: String, size: Dp, modifier: Modifier = Modifier) {
    val pictures = LocalPayNymPictures.current
    if (pictures != null) return PayNymPicture(pictures[paymentCode], size, modifier)
    val features = remember(paymentCode) { MockPepehash(paymentCode) }
    Canvas(modifier.size(size).clip(CircleShape)) {
        scale(this.size.width / GRID, pivot = Offset.Zero) { drawFrog(features) }
    }
}

/** The real pictures, by payment code. Null in an app that doesn't ask the directory. */
val LocalPayNymPictures = staticCompositionLocalOf<Map<String, ImageBitmap>?> { null }

/** The real picture from the PayNym directory. Without one it shows a grey outline, never a made-up frog. */
@Composable
fun PayNymPicture(picture: ImageBitmap?, size: Dp, modifier: Modifier = Modifier) {
    val shape = modifier.size(size).clip(CircleShape)
    if (picture != null) {
        Image(picture, contentDescription = null, shape, contentScale = ContentScale.Crop)
    } else {
        Icon(AppIcons.Person, contentDescription = null, shape.background(AppColors.LightGrey).padding(size / 5), tint = AppColors.TextMuted)
    }
}

/** Everyone in a wallet, overlapping, in the same order as its list of participants. */
@Composable
fun PepehashGroup(paymentCodes: List<String>, size: Dp, modifier: Modifier = Modifier) =
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(-size / 5)) {
        paymentCodes.forEach { Pepehash(it, size, Modifier.border(1.5.dp, AppColors.Charcoal, CircleShape)) }
    }

private const val GRID = 100f
private val backgrounds = listOf(0xFF3E6E8E, 0xFF7A4B4B, 0xFF5B5F8C, 0xFF8A6D3B, 0xFF4F7A6B, 0xFF6E4F7D, 0xFF5E6670, 0xFFA0674A).map(::Color)
private val skins = listOf(0xFF6FA84F, 0xFF8DBB5A, 0xFF4F9070, 0xFFA9B665, 0xFF5E9CA6, 0xFFC09A58).map(::Color)
private val armours = listOf(0xFF2B4C6F, 0xFF7C2F2F, 0xFF3A3A44, 0xFF5A4A78, 0xFF2F5B4C).map(::Color)
private val gold = Color(0xFFD9B45B)
private val straw = Color(0xFFC9A66B)
private val lip = Color(0xFFB0584C)
private val ink = AppColors.Ink

private fun DrawScope.shape(data: String, fill: Color) {
    val path = path(data)
    drawPath(path, fill, style = Fill)
    drawPath(path, ink, style = outline)
}

private fun DrawScope.line(data: String, color: Color = ink) = drawPath(path(data), color, style = outline)

private fun path(data: String): Path = PathParser().parsePathString(data).toPath()

private val outline = Stroke(2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)

private fun DrawScope.disc(x: Float, y: Float, radius: Float, fill: Color) {
    drawCircle(fill, radius, Offset(x, y))
    drawCircle(ink, radius, Offset(x, y), style = outline)
}

private fun DrawScope.drawFrog(features: MockPepehash) {
    val skin = skins[features.skin]
    val armour = armours[features.armour]
    drawRect(backgrounds[features.background], size = Size(GRID, GRID))
    shape("M8 102C10 86 24 80 50 80S90 86 92 102Z", armour)
    line("M20 91H80")
    if (features.headwear == Headwear.Kabuto) shape("M20 36L8 66L24 72ZM80 36L92 66L76 72Z", armour)
    shape("M50 36C72 36 84 48 84 62S70 85 50 85S16 76 16 62S28 36 50 36Z", skin)
    headwear(features.headwear, armour)
    eye(33f, skin, features.eyes, isPatched = false)
    eye(67f, skin, features.eyes, isPatched = features.eyes == Eyes.Patch)
    line("M46 60V60.5M54 60V60.5")
    when (features.mouth) {
        Mouth.Smile -> line("M26 66C34 78 66 78 74 66")
        Mouth.Flat -> line("M27 71H73")
        Mouth.Smirk -> line("M28 72C44 75 62 74 74 64")
        Mouth.Open -> shape("M30 67H70C66 80 34 80 30 67Z", lip)
    }
}

private fun DrawScope.headwear(kind: Headwear, armour: Color) = when (kind) {
    Headwear.Jingasa -> shape("M50 6C60 18 78 28 94 36C70 43 30 43 6 36C22 28 40 18 50 6Z", straw)
    Headwear.Kabuto -> {
        shape("M18 40C18 20 32 11 50 11S82 20 82 40C62 34 38 34 18 40Z", armour)
        shape("M50 32C36 28 29 18 29 4C34 14 41 21 50 22C59 21 66 14 71 4C71 18 64 28 50 32Z", gold)
    }
    Headwear.Headband -> {
        shape("M82 44L97 36L93 47L98 56L82 50Z", AppColors.White)
        shape("M19 47C28 32 72 32 81 47L83 54C70 42 30 42 17 54Z", AppColors.White)
        drawCircle(lip, 4f, Offset(50f, 40.5f))
    }
    Headwear.Topknot -> {
        shape("M44 24C38 12 62 12 56 24L58 31H42Z", ink)
        shape("M27 43C32 27 68 27 73 43C60 37 40 37 27 43Z", ink)
        line("M43 27H57", gold)
    }
}

private fun DrawScope.eye(x: Float, skin: Color, eyes: Eyes, isPatched: Boolean) {
    disc(x, 46f, 13f, skin)
    if (isPatched) {
        line("M${x - 12} 38L${x + 12} 54")
        drawRoundRect(ink, Offset(x - 8, 39f), Size(16f, 15f), CornerRadius(5f))
        return
    }
    disc(x, 47f, 9f, AppColors.White)
    drawCircle(ink, 4.4f, Offset(if (eyes == Eyes.Aside) x + 4 else x, 48f))
    if (eyes == Eyes.Sleepy) shape("M${x - 9} 47A9 9 0 0 1 ${x + 9} 47Z", skin)
}
