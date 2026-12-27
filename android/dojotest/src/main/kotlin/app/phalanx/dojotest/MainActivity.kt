package app.phalanx.dojotest

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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
            val model = viewModel<DojoTestModel>()
            val screen by model.screen.collectAsStateWithLifecycle()
            val actions = Actions(model)
            PhalanxTheme(notice = NOTICE) {
                if (screen.listings == null) {
                    HomeScreen(screen, actions)
                } else {
                    BackHandler(onBack = actions.closeDojoBay)
                    DojoBayScreen(screen, actions)
                }
            }
        }
    }
}
