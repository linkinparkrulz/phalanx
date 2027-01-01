package app.phalanx.designsystem

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em

/** The name and logo, on the first screen. */
@Composable
fun BrandHeader() {
    Column(Modifier.fillMaxWidth().padding(vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Image(painterResource(R.drawable.logo), contentDescription = null, Modifier.size(112.dp))
        Text(
            "YUMITORI",
            Modifier.padding(top = 20.dp, bottom = 4.dp).semantics { heading() },
            style = AppType.mainBalance.copy(letterSpacing = 0.12.em),
            color = AppColors.TextPrimary,
            textAlign = TextAlign.Center,
        )
        Text(
            "Collective defence. Individual sovereignty.",
            style = AppType.body,
            color = AppColors.TextSecondary,
            textAlign = TextAlign.Center,
        )
    }
}
