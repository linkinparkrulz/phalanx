package app.phalanx.signingtest

import android.graphics.Color
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import app.phalanx.designsystem.PhalanxTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            val model = viewModel<SigningTestModel>()
            val screen by model.screen.collectAsStateWithLifecycle()
            PhalanxTheme(notice = NOTICE) {
                val words = screen.words
                if (words == null) {
                    PracticeScreen(screen, Actions(model))
                } else {
                    // Keeps the words out of screenshots, recordings and the list of recent apps.
                    DisposableEffect(Unit) {
                        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE) }
                    }
                    BackHandler(onBack = model::hideWords)
                    WordsScreen(words, model::hideWords)
                }
            }
        }
    }
}
