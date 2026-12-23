package eu.clearmail.app.ui

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.compose.attachFiles
import eu.clearmail.app.compose.sharedContent
import eu.clearmail.app.compose.sharedFileCount
import eu.clearmail.app.ui.compose.ComposeScreen
import eu.clearmail.app.ui.list.ListActions
import eu.clearmail.app.ui.list.ListScreen
import eu.clearmail.app.ui.message.MessageScreen
import eu.clearmail.app.ui.outbox.OutboxScreen
import eu.clearmail.app.ui.settings.AccountScreen
import eu.clearmail.app.ui.settings.IdentitiesScreen
import eu.clearmail.app.ui.settings.InfoScreen
import eu.clearmail.app.ui.settings.LicensesScreen
import eu.clearmail.app.ui.settings.SettingsScreen
import eu.clearmail.app.ui.setup.SetupScreen
import kotlinx.coroutines.async

private const val SETUP = "setup"
private const val LIST = "list"
private const val MESSAGE = "message"
private const val SETTINGS = "settings"
private const val ACCOUNT = "account"
private const val INFO = "info"
private const val LICENSES = "licenses"
private const val COMPOSE = "compose"
private const val OUTBOX = "outbox"
private const val SENDERS = "senders"
private const val ID = "id"

/** [shared]: what another app has handed over, until [onSharedTaken]. */
@Composable
fun ClearMailScreens(graph: Graph, shared: Intent? = null, onSharedTaken: () -> Unit = {}) {
    // Decided once: without an account the app opens with the setup.
    var start by rememberSaveable { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        if (start == null) start = if (graph.db.accounts().all().isEmpty()) SETUP else LIST
    }
    val first = start ?: return
    val nav = rememberNavController()
    val context = LocalContext.current
    val notices = viewModel { NoticeViewModel(graph, context.applicationContext.resources::getString) }
    var forSharing by rememberSaveable { mutableStateOf(false) }
    fun write(id: Long) = nav.navigate("$COMPOSE/$id")
    LaunchedEffect(notices) { notices.reopened.collect(::write) }
    LaunchedEffect(shared) {
        val intent = shared ?: return@LaunchedEffect
        val authority = "${context.packageName}.files"
        val content = sharedContent(intent, authority)
        if (content != null && graph.db.accounts().all().isEmpty()) {
            forSharing = true
        } else if (content != null) {
            // Not in the scope of the screen: a draft must not end half done when the phone is turned.
            val (id, failed) = graph.scope.async {
                val id = graph.draftMaker.new(null, content.to, content.cc, content.bcc, content.subject, content.text)
                val failed = graph.draftMaker.attachFiles(id, content.files, context.applicationContext.contentResolver, authority)
                id to failed + sharedFileCount(intent) - content.files.size
            }.await()
            if (failed > 0) notices.show(R.string.file_not_attached)
            write(id)
        }
        onSharedTaken()
    }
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
                forSharing = forSharing,
                onDone = { nav.startOver(LIST) },
            )
        }
        composable(LIST) {
            ListScreen(
                graph, notices.host,
                ListActions(
                    openMessage = { nav.navigate("$MESSAGE/$it") },
                    changePassword = { nav.navigate("$ACCOUNT/$it") },
                    addAccount = { nav.navigate(SETUP) },
                    settings = { nav.navigate(SETTINGS) },
                    write = ::write,
                    outbox = { nav.navigate(OUTBOX) },
                    notOnPhone = { notices.show(R.string.not_on_phone) },
                ),
            )
        }
        composable("$MESSAGE/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
            MessageScreen(
                graph, entry.arguments!!.getLong(ID), notices.host, onBack = { nav.popBackStack(LIST, inclusive = false) }, onWrite = ::write,
            )
        }
        composable("$COMPOSE/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
            val id = entry.arguments!!.getLong(ID)
            ComposeScreen(
                graph, id, notices.host,
                onClosed = { saved ->
                    if (nav.popBackStack("$COMPOSE/{$ID}", inclusive = true) && saved) notices.show(R.string.draft_saved)
                },
                onSent = {
                    nav.popBackStack(LIST, inclusive = false)
                    notices.sent(id)
                },
            )
        }
        composable(OUTBOX) {
            OutboxScreen(
                graph, notices.host, onBack = { nav.popBackStack(LIST, inclusive = false) }, onEdit = ::write,
                onChangePassword = { nav.navigate("$ACCOUNT/$it") }, onTooLate = { notices.show(R.string.undo_too_late) },
            )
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
            val id = entry.arguments!!.getLong(ID)
            AccountScreen(
                graph, id, onSenders = { nav.navigate("$SENDERS/$id") }, onBack = { nav.popBackStack("$ACCOUNT/{$ID}", inclusive = true) },
            )
        }
        composable("$SENDERS/{$ID}", listOf(navArgument(ID) { type = NavType.LongType })) { entry ->
            IdentitiesScreen(graph, entry.arguments!!.getLong(ID), onBack = { nav.popBackStack("$SENDERS/{$ID}", inclusive = true) })
        }
        composable(INFO) { InfoScreen(onBack = { nav.popBackStack(SETTINGS, inclusive = false) }, onLicenses = { nav.navigate(LICENSES) }) }
        composable(LICENSES) { LicensesScreen(onBack = { nav.popBackStack(INFO, inclusive = false) }) }
    }
}

/** Opens [route] with nothing behind it. */
private fun NavHostController.startOver(route: String) = navigate(route) {
    popUpTo(graph.id) { inclusive = true }
}
