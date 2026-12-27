package app.phalanx.signingtest

import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.signer.FakeKeys
import app.phalanx.signer.KeyProtection
import app.phalanx.signer.VaultStore
import com.github.takahirom.roborazzi.captureRoboImage
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w390dp-h1900dp-xhdpi")
class ScreensTest {
    @get:Rule val compose = createComposeRule()
    @get:Rule val folder = TemporaryFolder()

    private val taps = mutableListOf<String>()
    private val actions = Actions(
        create = { threshold, count -> taps += "create $threshold of $count" },
        confirmCodes = { taps += "confirm" },
        approve = { member, _ -> taps += "approve $member" },
        delete = { taps += "delete" },
    )

    private fun show(name: String, screen: Screen) {
        compose.setContent {
            PhalanxTheme(notice = NOTICE) {
                screen.words?.let { WordsScreen(it) {} } ?: PracticeScreen(screen, actions)
            }
        }
        compose.onRoot().captureRoboImage("build/screens/$name.png")
    }

    private fun tap(text: String) = compose.onNodeWithText(text).performScrollTo().performClick()

    private fun practice(action: Practice.() -> Unit): Screen {
        val practice = Practice(VaultStore(File(folder.root, "vaults"), FakeKeys()))
        practice.create(2, 3)
        try {
            practice.action()
            return Screen(isLoaded = true, wallet = practice.view(), busy = null, protection = KeyProtection.SecureHardware)
        } finally {
            practice.close()
        }
    }

    @Test fun start() {
        show("start", Screen(isLoaded = true, busy = null, protection = KeyProtection.Software))
        tap("3 of 5")
        tap("Make practice wallet")
        assertEquals(listOf("create 3 of 5"), taps)
    }

    @Test fun code() {
        show("code", practice {})
        tap("They all match")
        assertEquals(listOf("confirm"), taps)
    }

    @Test fun approving() {
        show("approving", practice { confirmCodes(); propose(listOf("alice", "bob")) })
        tap("Approve as Alice")
        assertEquals(listOf("approve alice"), taps)
    }

    @Test fun signed() {
        lateinit var result: OldCopyResult
        val screen = practice { confirmCodes(); result = tryOldCopy(File(folder.root, "scratch")) }
        show("signed", screen.copy(oldCopy = result, replacement = ReplacementResult("carol", setOf("F968 9E65 7E24 815C"), true), recovery = Recovery(listOf("bob", "carol"), true)))
        compose.onNodeWithText("The old copy was refused").assertExists()
    }

    @Test fun broken() {
        show("broken", Screen(isLoaded = true, busy = null, isBroken = true, problem = "These files are an old copy."))
        tap("Delete practice wallet")
        compose.onNodeWithText("Delete").performClick()
        assertEquals(listOf("delete"), taps)
    }

    @Test fun words() = show("words", Screen(words = Words("bob", 2, List(25) { "ABANDON" })))
}
