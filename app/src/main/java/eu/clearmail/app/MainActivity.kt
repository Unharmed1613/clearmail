package eu.clearmail.app

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import eu.clearmail.app.ui.ClearMailScreens
import kotlinx.coroutines.launch
import eu.clearmail.app.ui.theme.ClearMailTheme

class MainActivity : ComponentActivity() {
    private val presence by viewModels<Presence>()

    /** What another app has handed over and no screen has taken yet. */
    private var shared by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Only once: neither after turning the phone nor when the app comes back from the list of recent apps.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) shared = intent
        val graph = (application as App).graph
        setContent {
            ClearMailTheme { Surface(Modifier.fillMaxSize()) { ClearMailScreens(graph, shared, onSharedTaken = { shared = null }) } }
        }
    }

    override fun onStart() {
        super.onStart()
        val graph = (application as App).graph
        presence.show(graph)
        // Android may have ended it, and now it certainly allows it again.
        graph.scope.launch { graph.startPush() }
    }

    /** What waits a few seconds for more is sent before Android may end the app. */
    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        presence.hide()
        (application as App).graph.engine.sendNow()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        shared = intent
    }
}

/** Outlives turning the phone, so that a window counts once and never seems to be gone in between. */
class Presence : ViewModel() {
    private var graph: Graph? = null

    fun show(graph: Graph) {
        if (this.graph != null) return
        this.graph = graph
        graph.windowVisible(true)
    }

    fun hide() {
        graph?.windowVisible(false)
        graph = null
    }

    override fun onCleared() = hide()
}
