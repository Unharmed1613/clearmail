package eu.clearmail.app.ui

import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityManager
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
import eu.clearmail.app.notify.OPEN_ACCOUNT
import eu.clearmail.app.notify.OPEN_INBOX
import eu.clearmail.app.notify.OPEN_MESSAGE
import eu.clearmail.app.notify.OPEN_NOTIFICATIONS
import eu.clearmail.app.notify.noticeId
import eu.clearmail.app.ui.compose.ComposeScreen
import eu.clearmail.app.ui.conversation.ConversationScreen
import eu.clearmail.app.ui.list.ListActions
import eu.clearmail.app.ui.list.ListScreen
import eu.clearmail.app.ui.outbox.OutboxScreen
import eu.clearmail.app.ui.search.SearchScreen
import eu.clearmail.app.ui.settings.AccountScreen
import eu.clearmail.app.ui.settings.AiScreen
import eu.clearmail.app.ui.settings.IdentitiesScreen
import eu.clearmail.app.ui.settings.ImageSendersScreen
import eu.clearmail.app.ui.settings.InfoScreen
import eu.clearmail.app.ui.settings.LicensesScreen
import eu.clearmail.app.ui.settings.NotificationsScreen
import eu.clearmail.app.ui.settings.SettingsScreen
import eu.clearmail.app.ui.setup.SetupScreen

private const val SETUP = "setup"
private const val LIST = "list"
private const val CONVERSATION = "conversation"
private const val SEARCH = "search"
private const val SETTINGS = "settings"
private const val ACCOUNT = "account"
private const val NOTIFICATIONS = "notifications"
private const val INFO = "info"
private const val LICENSES = "licenses"
private const val COMPOSE = "compose"
private const val OUTBOX = "outbox"
private const val SENDERS = "senders"
private const val IMAGE_SENDERS = "imageSenders"
private const val AI = "ai"
private const val ID = "id"
private const val FOLDER = "folder"
private const val CONVERSATION_ROUTE = "$CONVERSATION/{$ID}?$FOLDER={$FOLDER}"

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
    val notices = viewModel { context.applicationContext.let { app -> NoticeViewModel(graph, { app.resources }, { patience(app, it) }) } }
    fun write(id: Long) = nav.navigate("$COMPOSE/$id")
    LaunchedEffect(notices) { notices.reopened.collect(::write) }
    LaunchedEffect(shared) {
        if (shared != null && !nav.openFromNotice(graph, notices, shared)) notices.share(shared, context.applicationContext.contentResolver, "${context.packageName}.files")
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
                forSharing = notices.accountNeeded,
                onDone = {
                    notices.accountAdded()
                    nav.startOver(LIST)
                },
            )
        }
        composable(LIST) {
            ListScreen(
                graph, notices.host,
                ListActions(
                    openMessage = { id, folder -> nav.navigate("$CONVERSATION/$id" + if (folder == null) "" else "?$FOLDER=$folder") },
                    changePassword = { nav.navigate("$ACCOUNT/$it") },
                    addAccount = { nav.navigate(SETUP) },
                    settings = { nav.navigate(SETTINGS) },
                    search = { nav.navigate(SEARCH) },
                    write = ::write,
                    outbox = { nav.navigate(OUTBOX) },
                    notOnPhone = { notices.show(R.string.not_on_phone) },
                ),
            )
        }
        composable(
            CONVERSATION_ROUTE, listOf(navArgument(ID) { type = NavType.LongType }, navArgument(FOLDER) { type = NavType.LongType; defaultValue = 0L }),
        ) { entry ->
            ConversationScreen(
                graph, entry.arguments!!.getLong(ID), entry.arguments!!.getLong(FOLDER).takeIf { it != 0L }, notices.host,
                onBack = { nav.popBackStack(CONVERSATION_ROUTE, inclusive = true) }, onWrite = ::write,
            )
        }
        composable(SEARCH) {
            SearchScreen(graph, notices.host, onBack = { nav.popBackStack(SEARCH, inclusive = true) }, onOpen = { nav.navigate("$CONVERSATION/$it") })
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
                onNotifications = { nav.navigate(NOTIFICATIONS) },
                onImageSenders = { nav.navigate(IMAGE_SENDERS) },
                onAi = { nav.navigate(AI) },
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
        composable(NOTIFICATIONS) { NotificationsScreen(graph, onBack = { nav.popBackStack(NOTIFICATIONS, inclusive = true) }) }
        composable(IMAGE_SENDERS) { ImageSendersScreen(graph, onBack = { nav.popBackStack(IMAGE_SENDERS, inclusive = true) }) }
        composable(AI) { AiScreen(graph, onBack = { nav.popBackStack(AI, inclusive = true) }) }
        composable(INFO) { InfoScreen(onBack = { nav.popBackStack(SETTINGS, inclusive = false) }, onLicenses = { nav.navigate(LICENSES) }) }
        composable(LICENSES) { LicensesScreen(onBack = { nav.popBackStack(INFO, inclusive = false) }) }
    }
}

/** What a tap on a notification asks for. The ids can be old, and any app can send such an intent. False: it is something else. */
private suspend fun NavHostController.openFromNotice(graph: Graph, notices: NoticeViewModel, intent: Intent): Boolean {
    val id = intent.noticeId() ?: 0
    // An open draft stays where it is, below what opens now.
    fun toList() {
        val draft = "$COMPOSE/{$ID}"
        if (currentDestination?.route != draft && !popBackStack(draft, inclusive = false)) popBackStack(LIST, inclusive = false)
    }
    when (intent.action) {
        OPEN_MESSAGE -> {
            val folder = graph.db.moves().places(listOf(id)).firstOrNull()?.shownFolderId
            toList()
            when {
                graph.db.accounts().all().isEmpty() -> Unit
                folder == null -> notices.show(R.string.message_not_there)
                else -> navigate("$CONVERSATION/$id?$FOLDER=$folder")
            }
        }
        OPEN_INBOX -> toList()
        OPEN_NOTIFICATIONS -> {
            toList()
            navigate(NOTIFICATIONS)
        }
        OPEN_ACCOUNT -> {
            toList()
            if (graph.db.accounts().get(id) != null) navigate("$ACCOUNT/$id")
        }
        else -> return false
    }
    return true
}

/** So long a message with a button stays: longer for those who have told Android that they need more time or use a screen reader. */
private fun patience(app: Context, millis: Long): Long {
    val manager = app.getSystemService(AccessibilityManager::class.java)
    if (Build.VERSION.SDK_INT < 29) return if (manager.isTouchExplorationEnabled) maxOf(millis, 60_000) else millis
    val content = AccessibilityManager.FLAG_CONTENT_TEXT or AccessibilityManager.FLAG_CONTENT_CONTROLS
    return manager.getRecommendedTimeoutMillis(millis.toInt(), content).toLong()
}

/** Opens [route] with nothing behind it. */
private fun NavHostController.startOver(route: String) = navigate(route) {
    popUpTo(graph.id) { inclusive = true }
}
