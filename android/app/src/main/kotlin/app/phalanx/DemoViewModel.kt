package app.phalanx

import androidx.lifecycle.ViewModel
import app.phalanx.model.DemoAction
import app.phalanx.model.DemoEngine
import app.phalanx.model.DemoState
import app.phalanx.model.SampleData
import app.phalanx.model.Scenario
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Holds the demo in memory. Nothing is saved, so closing the app starts it over. */
class DemoViewModel : ViewModel() {
    private val mutableState = MutableStateFlow(SampleData.load(Scenario.Start, System.currentTimeMillis()))
    val state: StateFlow<DemoState> = mutableState.asStateFlow()

    fun act(action: DemoAction) =
        mutableState.update { DemoEngine.reduce(it, action, System.currentTimeMillis()) }
}
