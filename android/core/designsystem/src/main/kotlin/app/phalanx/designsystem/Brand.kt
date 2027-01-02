package app.phalanx.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/** The logo by itself. */
@Composable
fun BrandMark(size: Dp, modifier: Modifier = Modifier) = Image(painterResource(R.drawable.logo), contentDescription = null, modifier.size(size))

/** The archer and the name, as the header of the first screen. */
@Composable
fun BrandHeader() {
    // Leaves room for the choices below it on a short screen.
    val height = with(LocalDensity.current) { (LocalWindowInfo.current.containerSize.height.toDp() * 0.42f).coerceIn(180.dp, 356.dp) }
    Box(Modifier.fillMaxWidth().height(height).background(AppColors.LogoBlue).clipToBounds(), Alignment.TopCenter) {
        Archer(height * 1.3f, Modifier.offset(x = 16.dp, y = 20.dp))
    }
    Text(
        "YUMITORI",
        Modifier.fillMaxWidth().feathers().padding(vertical = 24.dp).semantics { heading() },
        style = AppType.mainBalance.copy(letterSpacing = 0.12.em),
        color = AppColors.TextPrimary,
        textAlign = TextAlign.Center,
    )
}
