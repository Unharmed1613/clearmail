package eu.clearmail.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.ui.setup.SetupScreen

private const val SETUP = "setup"
private const val LIST = "list"

@Composable
fun ClearMailScreens(graph: Graph) {
    // Decided once: without an account the app opens with the setup.
    var start by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (start == null) start = if (graph.db.accounts().all().isEmpty()) SETUP else LIST
    }
    val first = start ?: return
    val nav = rememberNavController()
    NavHost(nav, startDestination = first) {
        composable(SETUP) {
            SetupScreen(
                graph,
                onBack = if (nav.previousBackStackEntry == null) null else ({ nav.popBackStack() }),
                onDone = { nav.startOver(LIST) },
            )
        }
        composable(LIST) {
            Column {
                Text(stringResource(R.string.inbox))
                TextButton({}, Modifier.testTag("menu")) { Text(stringResource(R.string.menu)) }
                TextButton({ nav.navigate(SETUP) }) { Text(stringResource(R.string.add_account)) }
            }
        }
    }
}

/** Opens [route] with nothing behind it. */
private fun NavHostController.startOver(route: String) = navigate(route) {
    popUpTo(graph.id) { inclusive = true }
}
