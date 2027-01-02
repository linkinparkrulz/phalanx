package app.phalanx.wallet

import android.Manifest
import android.os.ParcelFileDescriptor
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.phalanx.designsystem.PhalanxTheme
import app.phalanx.phone.ScanButton
import app.phalanx.phone.keystoreKey
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** What needs a real phone: its Keystore, and its camera if it has one. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class LockAndCameraTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun thePinOpensTheAppAndIsAskedForAgainAfterAMinute() {
        val file = File(instrumentation.targetContext.noBackupFilesDir, "pin")
        try {
            runBlocking { check(AppLock(file, ::keystoreKey).set("402713")) }
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntilAtLeastOneExists(hasText("Enter your PIN"), 30_000)
                "402712".forEach(::tap)
                compose.waitUntilAtLeastOneExists(hasText("That isn't your PIN."), 30_000)
                "402713".forEach(::tap)
                compose.waitUntilDoesNotExist(hasText("Enter your PIN"), 30_000)
                it.moveToState(Lifecycle.State.CREATED)
                Thread.sleep(61_000)
                it.moveToState(Lifecycle.State.RESUMED)
                compose.waitUntilAtLeastOneExists(hasText("Enter your PIN"), 30_000)
            }
        } finally {
            file.delete()
        }
    }

    private fun tap(digit: Char) {
        compose.onNodeWithText("$digit").performScrollTo().performClick()
    }

    @Test fun theScannerShowsThePictureOrSaysWhyNot() {
        // Android 8 has no other way. It is done once its output ends.
        val grant = instrumentation.uiAutomation.executeShellCommand("pm grant ${instrumentation.targetContext.packageName} ${Manifest.permission.CAMERA}")
        ParcelFileDescriptor.AutoCloseInputStream(grant).use { it.readBytes() }
        ActivityScenario.launch(ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { it.setContent { PhalanxTheme { ScanButton("Scan", "Wrong", { null as String? }, {}) } } }
            compose.onNodeWithText("Scan").performClick()
            compose.waitUntilAtLeastOneExists(hasText("The camera doesn't work") or hasText("Hold the phone", substring = true), 30_000)
            // Long enough for a camera to fail.
            Thread.sleep(5_000)
            compose.waitUntilAtLeastOneExists(hasText("The camera doesn't work") or hasText("Hold the phone", substring = true), 5_000)
            compose.onNode(hasContentDescription("Back")).performClick()
            compose.waitUntilDoesNotExist(hasContentDescription("Back"), 5_000)
        }
    }
}
