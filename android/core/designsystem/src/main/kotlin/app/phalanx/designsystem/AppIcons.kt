package app.phalanx.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** Original outlined icons on a 24 dp grid. */
object AppIcons {
    val Menu = icon("M4 7H20M4 12H20M4 17H20")
    val Back = icon("M20 12H4M10 6L4 12L10 18")
    val Forward = icon("M9 6L15 12L9 18")
    val More = icon("M12 5.5V5.6M12 12V12.1M12 18.5V18.6", width = 2.6f)
    val Eye = icon("M2.5 12C5 7.5 8.2 5.5 12 5.5S19 7.5 21.5 12C19 16.5 15.8 18.5 12 18.5S5 16.5 2.5 12Z" + circle(12f, 12f, 3f))
    val EyeOff = icon("M2.5 12C5 7.5 8.2 5.5 12 5.5S19 7.5 21.5 12C19 16.5 15.8 18.5 12 18.5S5 16.5 2.5 12ZM4 20L20 4")
    val Wallet = icon("M4 7.5V18.5H20V7.5ZM4 7.5L15 4.5V7.5M16 13H16.1")
    val Activity = icon("M3 12H7L10 5L14 19L17 12H21")
    val People = icon(circle(9f, 8.5f, 3.5f) + "M3 19.5C3 15.8 5.6 14 9 14S15 15.8 15 19.5M15.5 5.3A3.5 3.5 0 0 1 15.5 11.7M17.5 14.4C19.8 15 21 16.8 21 19.5")
    val Person = icon(circle(12f, 8f, 3.7f) + "M5 20C5 16 8 14 12 14S19 16 19 20")
    val Network = icon(circle(12f, 12f, 8.5f) + "M3.5 12H20.5M12 3.5C7.5 8.5 7.5 15.5 12 20.5M12 3.5C16.5 8.5 16.5 15.5 12 20.5")
    val Settings = icon("M4 8H12M18 8H20M4 16H6M12 16H20" + circle(15f, 8f, 2.6f) + circle(9f, 16f, 2.6f))
    val Receive = icon("M12 4V16M7 11L12 16L17 11M5 20H19")
    val Send = icon("M12 16V4M7 9L12 4L17 9M5 20H19")
    val Check = icon("M5 12.5L10 17.5L19.5 7")
    val Close = icon("M6 6L18 18M18 6L6 18")
    val Clock = icon(circle(12f, 12f, 8.5f) + "M12 7V12L15.5 14")
    val Warning = icon("M12 4L21 19.5H3ZM12 10V14M12 16.8V16.9")
    val Info = icon(circle(12f, 12f, 8.5f) + "M12 11V16.5M12 7.6V7.7")
    val Offline = icon("M4 4L20 20M3 10.5A13 13 0 0 1 7.5 7.6M11.5 6.5A13 13 0 0 1 21 10.5M6.5 14A8 8 0 0 1 11 11.7M12 18.5V18.6")
    val Copy = icon("M9 9H19V20H9ZM15 9V4H5V15H9")
    val Share = icon("M12 14V3.5M8 7L12 3.5L16 7M6 11H5V20H19V11H18")
    val Add = icon("M12 5V19M5 12H19")
    val Shield = icon("M12 3.5L19.5 6.5V11.5C19.5 16 16.5 19 12 20.5C7.5 19 4.5 16 4.5 11.5V6.5Z")
    val Coins = icon("M3.5 8C3.5 6 6 5 9 5S14.5 6 14.5 8S12 11 9 11S3.5 10 3.5 8ZM3.5 8V13C3.5 15 6 16 9 16M9.5 15C9.5 13 12 12 15 12S20.5 13 20.5 15S18 18 15 18S9.5 17 9.5 15ZM9.5 15V17.5C9.5 19.5 12 20.5 15 20.5S20.5 19.5 20.5 17.5V15")
    val Lock = icon("M5.5 11H18.5V20H5.5ZM8 11V8A4 4 0 0 1 16 8V11")
    val Document = icon("M6 3.5H14L18.5 8V20.5H6ZM14 3.5V8H18.5M9 12.5H15M9 16H15")
    val Qr = icon("M4 4H10V10H4ZM14 4H20V10H14ZM4 14H10V20H4ZM14 14H16V16H14ZM20 14V16M18 18V20H20M14 20V19")
    val Edit = icon("M4 20L5 15.5L16 4.5L19.5 8L8.5 19ZM13.5 7L17 10.5")

    /** Three overlapping shields: many holders, one line. */
    val Logo = icon(
        "M12 3L16.5 4.8V9.5C16.5 12.5 14.8 14.6 12 15.8C9.2 14.6 7.5 12.5 7.5 9.5V4.8Z" +
            "M7.5 8.2L3 10V14.2C3 17 4.7 19.2 7.5 20.5C9.6 19.6 11.1 18 11.7 16" +
            "M16.5 8.2L21 10V14.2C21 17 19.3 19.2 16.5 20.5C14.4 19.6 12.9 18 12.3 16",
        width = 1.4f,
    )

    private fun circle(x: Float, y: Float, r: Float) =
        "M${x - r} ${y}A$r $r 0 1 1 ${x + r} ${y}A$r $r 0 1 1 ${x - r} ${y}Z"

    private fun icon(path: String, width: Float = 1.7f): ImageVector =
        ImageVector.Builder(
            defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f,
        ).addPath(
            pathData = addPathNodes(path),
            stroke = SolidColor(Color.White),
            strokeLineWidth = width,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
        ).build()
}
