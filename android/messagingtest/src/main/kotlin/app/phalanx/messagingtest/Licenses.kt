package app.phalanx.messagingtest

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalResources
import app.phalanx.designsystem.AppColors
import app.phalanx.designsystem.AppIcons
import app.phalanx.designsystem.BodyText
import app.phalanx.designsystem.NavigationRow
import app.phalanx.designsystem.Section
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

const val SOURCE = "https://github.com/linkinparkrulz/phalanx"

/** One license text and everything in the app that comes with it. Written by licenses/collect.py. */
@Serializable
class License(val names: List<String>, val license: String, val text: String) {
    val title get() = if (names.size > 2) "${names[0]} and ${names.size - 1} more" else names.joinToString()

    companion object {
        fun all(resources: Resources): List<License> =
            Json.decodeFromString(resources.openRawResource(R.raw.licenses).bufferedReader().use { it.readText() })
    }
}

@Composable
private fun licenses() = LocalResources.current.let { remember(it) { License.all(it) } }

@Composable
fun LicensesRow(actions: Actions) = Section("About") {
    NavigationRow("Licenses", "Free software, without any warranty", icon = AppIcons.Document) { actions.open(Page.Licenses) }
}

@Composable
fun LicensesPage(actions: Actions) {
    BodyText(
        "Phalanx is free software: you may share and change it under the GNU General Public License, version 3. It comes without " +
            "any warranty. Its source code is at $SOURCE",
    )
    val licenses = licenses()
    Section("This app") { Row(licenses, 0, actions) }
    Section("Made by others") { for (index in 1..licenses.lastIndex) Row(licenses, index, actions) }
}

@Composable
private fun Row(licenses: List<License>, index: Int, actions: Actions) =
    NavigationRow(licenses[index].title, licenses[index].license) { actions.open(Page.License(index)) }

@Composable
fun LicensePage(index: Int) {
    val license = licenses().getOrNull(index) ?: return
    BodyText(license.names.joinToString("\n"), color = AppColors.TextPrimary)
    BodyText(license.license)
    // One text of this length is slow to lay out.
    license.text.split("\n\n").forEach { BodyText(it) }
}
