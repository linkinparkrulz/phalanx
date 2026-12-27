package app.phalanx.designsystem

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks each foreground against the backgrounds it is used on, following WCAG AA. */
class ContrastTest {
    private val page = listOf(AppColors.Midnight, AppColors.DarkGunmetal)
    private val card = page + AppColors.Gunmetal

    @Test
    fun `text is readable`() {
        check(4.5, AppColors.TextPrimary, card + AppColors.LightGunmetal + AppColors.SlateBlue)
        check(4.5, AppColors.TextSecondary, card + AppColors.LightGunmetal)
        check(4.5, AppColors.TextMuted, card)
        check(4.5, AppColors.IceBlue, card)
        check(4.5, AppColors.Success, card)
        check(4.5, AppColors.White, listOf(AppColors.DeepBlue))
        check(4.5, AppColors.DeepBlue, listOf(AppColors.White))
        // Error text is 4.41 on Gunmetal cards, so it stays on the page and in dialogs.
        check(4.5, AppColors.Error, page)
    }

    @Test
    fun `icons and borders are visible`() = listOf(
        AppColors.ArcticBlue, AppColors.Success, AppColors.Warning, AppColors.Error,
        AppColors.Information, AppColors.TextMuted,
    ).forEach { check(3.0, it, card) }

    private fun check(minimum: Double, foreground: Color, backgrounds: List<Color>) = backgrounds.forEach {
        val lighter = maxOf(foreground.luminance(), it.luminance()) + 0.05
        val darker = minOf(foreground.luminance(), it.luminance()) + 0.05
        val ratio = lighter / darker
        assertTrue("$foreground on $it is only $ratio", ratio >= minimum)
    }
}
