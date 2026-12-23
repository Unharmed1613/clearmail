package eu.clearmail.app.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import eu.clearmail.app.ui.settings.AccountScreen
import eu.clearmail.app.ui.settings.InfoScreen
import eu.clearmail.app.ui.settings.LicensesScreen
import eu.clearmail.app.ui.settings.SettingsScreen
import eu.clearmail.app.ui.setup.SetupScreen

private const val SETUP = "setup"
private const val LIST = "list"
private const val MESSAGE = "message"
private const val SETTINGS = "settings"
private const val ACCOUNT = "account"
private const val INFO = "info"
private const val LICENSES = "licenses"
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
    val accounts by remember { graph.db.accounts().count() }.collectAsStateWithLifecycle(null)
    LaunchedEffect(accounts) {
        // The last account was removed: there is nothing left to show.
        if (accounts == 0 && nav.currentDestination?.route.let { it != null && it != SETUP }) nav.startOver(SETUP)
    }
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
                    changePassword = { nav.navigate("$ACCOUNT/$it") },
                    addAccount = { nav.navigate(SETUP) },
                    settings = { nav.navigate(SETTINGS) },
                ),
            )
        }
        composable("$MESSAGE/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
            MessageScreen(graph, entry.arguments!!.getLong(ID), onBack = { nav.popBackStack(LIST, inclusive = false) })
        }
        composable(SETTINGS) {
            SettingsScreen(
                graph,
                onBack = { nav.popBackStack(LIST, inclusive = false) },
                onAccount = { nav.navigate("$ACCOUNT/$it") },
                onAddAccount = { nav.navigate(SETUP) },
                onAbout = { nav.navigate(INFO) },
            )
        }
        composable("$ACCOUNT/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
            // Closes only itself: after the last account is removed the setup may already be open.
            AccountScreen(graph, entry.arguments!!.getLong(ID), onBack = { nav.popBackStack("$ACCOUNT/{$ID}", inclusive = true) })
        }
        composable(INFO) { InfoScreen(onBack = { nav.popBackStack(SETTINGS, inclusive = false) }, onLicenses = { nav.navigate(LICENSES) }) }
        composable(LICENSES) { LicensesScreen(onBack = { nav.popBackStack(INFO, inclusive = false) }) }
    }
}

/** Opens [route] with nothing behind it. */
private fun NavHostController.startOver(route: String) = navigate(route) {
    popUpTo(graph.id) { inclusive = true }
}
