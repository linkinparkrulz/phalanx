package app.phalanx.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks each foreground against the backgrounds it is used on, following WCAG AA. */
class ContrastTest {
    private val dark = listOf(AppColors.Midnight, AppColors.DarkGunmetal)
    private val page = dark + AppColors.Gunmetal

    @Test
    fun `text is readable`() {
        check(4.5, AppColors.TextPrimary, page + AppColors.LightGunmetal + AppColors.SlateBlue)
        check(4.5, AppColors.TextSecondary, page + AppColors.LightGunmetal)
        check(4.5, AppColors.TextMuted, page)
        check(4.5, AppColors.IceBlue, page)
        check(4.5, AppColors.Success, page)
        check(4.5, AppColors.ArcticBlue, page)
        check(4.5, AppColors.Warning, page)
        check(4.5, AppColors.White, listOf(AppColors.DeepBlue))
        check(4.5, AppColors.DeepBlue, listOf(AppColors.White))
        // Error text is 4.41 on Gunmetal, so it is only used in dialogs.
        check(4.5, AppColors.Error, dark)
    }

    @Test
    fun `icons and borders are visible`() = listOf(
        AppColors.ArcticBlue, AppColors.Success, AppColors.Warning, AppColors.Error,
        AppColors.Information, AppColors.TextMuted,
    ).forEach { check(3.0, it, page + AppColors.LightGunmetal) }

    private fun check(minimum: Double, foreground: Color, backgrounds: List<Color>) = backgrounds.forEach {
        val lighter = maxOf(foreground.luminance(), it.luminance()) + 0.05
        val darker = minOf(foreground.luminance(), it.luminance()) + 0.05
        val ratio = lighter / darker
        assertTrue("$foreground on $it is only $ratio", ratio >= minimum)
    }
}
