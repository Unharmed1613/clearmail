package eu.clearmail.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import eu.clearmail.app.Graph
import eu.clearmail.app.ui.list.ListActions
import eu.clearmail.app.ui.list.ListScreen
import eu.clearmail.app.ui.message.MessageScreen
import eu.clearmail.app.ui.setup.SetupScreen

private const val SETUP = "setup"
private const val LIST = "list"
private const val MESSAGE = "message"
private const val ID = "id"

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
            ListScreen(
                graph,
                ListActions(
                    openMessage = { nav.navigate("$MESSAGE/$it") },
                    changePassword = {},
                    addAccount = { nav.navigate(SETUP) },
                    settings = {},
                ),
            )
        }
        composable("$MESSAGE/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
            MessageScreen(graph, entry.arguments!!.getLong(ID), onBack = { nav.popBackStack(LIST, inclusive = false) })
        }
    }
}

/** Opens [route] with nothing behind it. */
private fun NavHostController.startOver(route: String) = navigate(route) {
    popUpTo(graph.id) { inclusive = true }
}
