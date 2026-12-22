package eu.clearmail.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import eu.clearmail.app.ui.ClearMailScreens
import eu.clearmail.app.ui.theme.ClearMailTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val graph = (application as App).graph
        setContent {
            ClearMailTheme { Surface(Modifier.fillMaxSize()) { ClearMailScreens(graph) } }
        }
    }
}
