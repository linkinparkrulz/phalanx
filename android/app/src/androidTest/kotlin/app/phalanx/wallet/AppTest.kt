package app.phalanx.wallet

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** The installed app from its first start, without any network. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class AppTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun aNewOwnerGetsAsFarAsTheDojo() {
        compose.waitUntilAtLeastOneExists(hasText("YUMITORI"), 30_000)
        compose.onNodeWithText("Start new").performClick()
        compose.onNode(hasSetTextAction()).performTextInput("Jo")
        compose.onNodeWithText("Continue").performClick()
        // Making a payment code and saving it with the phone's own keys.
        compose.waitUntilAtLeastOneExists(hasText("Connect to a Dojo"), 60_000)
        // It is still there for a new screen.
        compose.activityRule.scenario.recreate()
        compose.waitUntilAtLeastOneExists(hasText("Connect to a Dojo"), 30_000)
    }
}
