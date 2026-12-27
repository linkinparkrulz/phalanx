package app.phalanx.designsystem

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.phalanx.model.BitcoinNetwork
import app.phalanx.model.Denomination

private val Inter = FontFamily(
    Font(R.font.inter_regular, FontWeight.Normal),
    Font(R.font.inter_medium, FontWeight.Medium),
)

private val PlexMono = FontFamily(
    Font(R.font.plex_mono_regular, FontWeight.Normal),
    Font(R.font.plex_mono_medium, FontWeight.Medium),
)

private fun inter(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = Inter, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

private fun mono(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
    TextStyle(fontFamily = PlexMono, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight)

/** Text styles from the design document. Transaction amounts, addresses and ids are monospace. */
object AppType {
    /** Balances use even-width digits, so they line up without the wider monospace letters. */
    val mainBalance = inter(32, 40, FontWeight.Medium).copy(fontFeatureSettings = "tnum")
    val rowBalance = inter(16, 22, FontWeight.Medium).copy(fontFeatureSettings = "tnum")
    val amount = mono(16, 22, FontWeight.Medium)
    val technical = mono(13, 20)
    val screenTitle = inter(20, 26, FontWeight.Medium)
    val walletName = inter(17, 24, FontWeight.Medium)
    val body = inter(15, 22)
    val bodyMedium = inter(15, 22, FontWeight.Medium)
    val secondary = inter(13, 19)
    val section = inter(13, 19, FontWeight.Medium)
    val button = inter(15, 20, FontWeight.Medium)
}

object AppShapes {
    val card = RoundedCornerShape(8.dp)
    val control = RoundedCornerShape(6.dp)

    /** Only for a screen's one main action. */
    val mainAction = RoundedCornerShape(percent = 50)
    val dialog = RoundedCornerShape(10.dp)
}

/** App-wide choices about how amounts appear. */
@Immutable
data class AmountDisplay(
    val isHidden: Boolean = false,
    val denomination: Denomination = Denomination.Btc,
    val network: BitcoinNetwork = BitcoinNetwork.Mainnet,
) {
    val unit get() = denomination.unit(network)
}

val LocalAmountDisplay = staticCompositionLocalOf { AmountDisplay() }

private val colors = darkColorScheme(
    primary = AppColors.ArcticBlue,
    onPrimary = AppColors.Ink,
    primaryContainer = AppColors.SlateBlue,
    onPrimaryContainer = AppColors.TextPrimary,
    secondary = AppColors.IceBlue,
    onSecondary = AppColors.Ink,
    secondaryContainer = AppColors.SlateBlue,
    onSecondaryContainer = AppColors.TextPrimary,
    background = AppColors.Grey,
    onBackground = AppColors.TextPrimary,
    surface = AppColors.Grey,
    onSurface = AppColors.TextPrimary,
    surfaceVariant = AppColors.Grey,
    onSurfaceVariant = AppColors.TextSecondary,
    surfaceContainerLowest = AppColors.Charcoal,
    surfaceContainerLow = AppColors.Graphite,
    surfaceContainer = AppColors.Graphite,
    surfaceContainerHigh = AppColors.Graphite,
    surfaceContainerHighest = AppColors.LightGrey,
    surfaceTint = Color.Transparent,
    outline = AppColors.Outline,
    outlineVariant = AppColors.Divider,
    error = AppColors.Error,
    onError = AppColors.Ink,
)

private val typography = Typography().run {
    copy(
        titleLarge = AppType.screenTitle,
        titleMedium = AppType.walletName,
        bodyLarge = AppType.body,
        bodyMedium = AppType.body,
        bodySmall = AppType.secondary,
        labelLarge = AppType.button,
        labelMedium = AppType.section,
        labelSmall = AppType.secondary,
        headlineSmall = AppType.screenTitle,
    )
}

/** The only theme. The wallpaper never changes these colours, and there is no light version yet. */
@Composable
fun PhalanxTheme(
    amounts: AmountDisplay = AmountDisplay(),
    /** Stands at the top of every screen. */
    notice: String = DEMO_NOTICE,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = colors,
        typography = typography,
        shapes = Shapes(
            extraSmall = AppShapes.control,
            small = AppShapes.control,
            medium = AppShapes.card,
            large = AppShapes.dialog,
            extraLarge = AppShapes.dialog,
        ),
    ) {
        CompositionLocalProvider(LocalAmountDisplay provides amounts, LocalNotice provides notice, content = content)
    }
}
