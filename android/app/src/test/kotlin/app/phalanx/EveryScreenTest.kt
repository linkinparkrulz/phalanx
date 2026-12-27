package app.phalanx

import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import app.phalanx.designsystem.AmountDisplay
import app.phalanx.designsystem.DEMO_NOTICE
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.model.DemoAction
import app.phalanx.model.Scenario
import app.phalanx.ui.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EveryScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val amount = Regex("""\d+\.\d{8}|\d{1,3}(,\d{3})+""")

    @Test
    fun `every screen is marked as a demo`() = onEveryScreen(Scenario.Standard) { route ->
        compose.onNodeWithText(DEMO_NOTICE).assertExists("$route has no demo notice")
    }

    @Test
    fun `hidden balances reach neither the screen nor a screen reader`() =
        onEveryScreen(Scenario.Busy, DemoAction.ToggleBalances) { route ->
            // Settings shows what each format looks like, not anyone's balance.
            if (route != Route.Settings) {
                spoken().forEach { assertFalse("$route says \"$it\"", amount.containsMatchIn(it)) }
            }
        }

    @Test
    fun `everything that can be tapped has a name`() = onEveryScreen(Scenario.Standard) { route ->
        nodes().filter { SemanticsProperties.Role in it.config || it.config.contains(androidx.compose.ui.semantics.SemanticsActions.OnClick) }
            .forEach { assertTrue("$route has a nameless control", words(it).any(String::isNotBlank)) }
    }

    @Test
    fun `the list of screens is complete`() {
        val tested = allRoutes(sample()).map { it::class }.toSet()
        val declared = Route::class.java.declaredClasses.filter { Route::class.java.isAssignableFrom(it) && !it.isInterface }
        assertEquals(declared.map { it.simpleName }.toSet(), tested.map { it.java.simpleName }.toSet())
    }

    private fun onEveryScreen(scenario: Scenario, vararg actions: DemoAction, check: (Route) -> Unit) {
        val state = sample(scenario, *actions)
        val routes = allRoutes(state)
        val route = mutableStateOf(routes.first())
        compose.setContent {
            PhalanxTheme(AmountDisplay(state.settings.hideBalances, state.settings.denomination)) {
                key(route.value) { Screen(testUi(state), route.value) }
            }
        }
        routes.forEach {
            route.value = it
            compose.waitForIdle()
            check(it)
        }
    }

    private fun nodes(): List<SemanticsNode> {
        fun collect(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::collect)
        return compose.onAllNodes(isRoot()).fetchSemanticsNodes().flatMap(::collect)
    }

    private fun words(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() +
            listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)

    private fun spoken() = nodes().flatMap(::words)
}
