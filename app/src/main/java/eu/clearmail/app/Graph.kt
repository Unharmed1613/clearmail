package eu.clearmail.app

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.room.Room
import com.fsck.k9.mail.ssl.LocalKeyStore
import com.fsck.k9.mail.ssl.TrustManagerFactory
import eu.clearmail.app.ai.AiClient
import eu.clearmail.app.ai.AiSettings
import eu.clearmail.app.ai.HttpAiClient
import eu.clearmail.app.compose.ContactSearch
import eu.clearmail.app.compose.DraftMaker
import eu.clearmail.app.compose.PhoneContacts
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.CredentialStore
import eu.clearmail.app.data.KeystoreCredentialStore
import eu.clearmail.app.data.MIGRATION_1_2
import eu.clearmail.app.data.MIGRATION_2_3
import eu.clearmail.app.data.MIGRATION_3_4
import eu.clearmail.app.data.MIGRATION_4_5
import eu.clearmail.app.data.MIGRATION_5_6
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.Settings
import eu.clearmail.app.mail.ImapMailServerFactory
import eu.clearmail.app.mail.HttpUnsubscribeClient
import eu.clearmail.app.mail.MailSender
import eu.clearmail.app.mail.UnsubscribeClient
import eu.clearmail.app.mail.Unsubscribing
import eu.clearmail.app.mail.SmtpMailSender
import eu.clearmail.app.mail.TlsSocketFactory
import eu.clearmail.app.mail.PushHost
import eu.clearmail.app.notify.AndroidNoticeBoard
import eu.clearmail.app.notify.Announcer
import eu.clearmail.app.notify.NoticeBoard
import eu.clearmail.app.push.AndroidLimits
import eu.clearmail.app.push.PhoneLimits
import eu.clearmail.app.push.PhonePushHost
import eu.clearmail.app.push.Push
import eu.clearmail.app.push.startPush
import eu.clearmail.app.setup.AccountCheck
import eu.clearmail.app.setup.AccountChecker
import eu.clearmail.app.setup.Autoconfig
import eu.clearmail.app.setup.Lookup
import eu.clearmail.app.setup.PhoneDns
import eu.clearmail.app.sync.Drafts
import eu.clearmail.app.sync.Outbox
import eu.clearmail.app.sync.ServerSearch
import eu.clearmail.app.sync.SyncEngine
import eu.clearmail.app.sync.keepFetching
import eu.clearmail.app.sync.scheduleSending
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/** Everything the screens need, put together once per process. */
class Graph(
    val db: MailDb,
    val files: BodyFiles,
    val outgoingFiles: OutgoingFiles,
    val credentials: CredentialStore,
    val settings: Settings,
    val engine: SyncEngine,
    val lookup: suspend (email: String) -> Lookup,
    val check: AccountCheck,
    val sender: MailSender,
    val contacts: ContactSearch,
    context: Context,
    /** The network the phone uses. Null: none at all. */
    val network: Flow<Long?>,
    val board: NoticeBoard,
    pushHost: PushHost,
    val limits: PhoneLimits,
    val ai: AiClient,
    unsubscribe: UnsubscribeClient,
    /** Begins to wait for new messages if an account wants that. False: Android does not allow it now. */
    val startPush: suspend () -> Boolean,
) {
    val online: Flow<Boolean> = network.map { it != null }.distinctUntilChanged()

    private var windows = 0
    private val front = MutableStateFlow(false)

    /** The user is looking at the app, in one window or more. */
    val inFront: StateFlow<Boolean> = front

    /** On the main thread, as often with false as with true. */
    fun windowVisible(visible: Boolean) {
        windows += if (visible) 1 else -1
        front.value = windows > 0
    }

    val announcer = Announcer(db, board, inFront)

    /** For work that goes on when its screen closes. */
    val scope: CoroutineScope = engine.scope
    val push = Push(db, engine, network, pushHost)
    val moves = engine.moves
    val aiSettings = AiSettings(settings, credentials)
    val unsubscribing = Unsubscribing(db.messages(), unsubscribe, scope)
    val serverSearch = ServerSearch(db, engine)

    val drafts = Drafts(db, outgoingFiles, engine)
    /** For files that are needed only for a moment. */
    val cacheDir = context.cacheDir
    val draftMaker = DraftMaker(db, outgoingFiles, files, engine, context)

    /** While the app is open a timer sends on time; the scheduled work also sends when it has been closed. */
    val outbox: Outbox = Outbox(db, outgoingFiles, credentials, sender, engine, settings, { wait ->
        scheduleSending(context, wait)
        sendAfter(wait)
    })

    /** What Android starts about every 15 minutes. */
    suspend fun fetchInBackground() {
        if (engine.refreshInBackground()) settings.setBackgroundFetchAt(System.currentTimeMillis())
        // Before the work ends, because then Android may stop the app at any time.
        announcer.update()
        startPush()
        push.retryNow()
    }

    private fun sendAfter(wait: Long) {
        scope.launch {
            delay(wait)
            outbox.sendDue()
        }
    }
}

fun createGraph(context: Context): Graph {
    val app = context.applicationContext
    // The folder stays empty: clearmail offers no exceptions for certificates that are not valid.
    val certificates = File(app.noBackupFilesDir, "certificates").apply { mkdirs() }
    val sockets = TlsSocketFactory(TrustManagerFactory.createInstance(LocalKeyStore { certificates }))
    val db = Room.databaseBuilder(app, MailDb::class.java, "clearmail.db").addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6).build()
    val files = BodyFiles(File(app.filesDir, "mail"))
    val outgoingFiles = OutgoingFiles(File(app.filesDir, "outgoing"))
    val credentials = KeystoreCredentialStore(PreferenceDataStoreFactory.create { app.preferencesDataStoreFile("credentials") })
    val servers = ImapMailServerFactory(sockets, File(app.cacheDir, "parts"), BuildConfig.VERSION_NAME)
    val http = OkHttpClient()
    return Graph(
        db = db,
        files = files,
        outgoingFiles = outgoingFiles,
        credentials = credentials,
        settings = Settings(PreferenceDataStoreFactory.create { app.preferencesDataStoreFile("settings") }),
        engine = SyncEngine(db, files, outgoingFiles, credentials, servers),
        lookup = Autoconfig(http, PhoneDns())::lookup,
        sender = SmtpMailSender(sockets),
        contacts = PhoneContacts(app),
        context = app,
        check = AccountChecker(sockets, BuildConfig.VERSION_NAME),
        network = network(app.getSystemService(ConnectivityManager::class.java)),
        board = AndroidNoticeBoard(app),
        pushHost = PhonePushHost(app),
        limits = AndroidLimits(app),
        ai = HttpAiClient(http),
        unsubscribe = HttpUnsubscribeClient(http),
        startPush = { startPush(app) },
    ).also { it.startBackground(app) }
}

/** What runs without a screen. Not part of building the graph, because tests build one as well. */
private fun Graph.startBackground(app: Context) {
    scope.launch { outbox.sendDue() }
    scope.launch { engine.tidyUp() }
    scope.launch { keepFetching(app, db) }
    scope.launch { announcer.run() }
    scope.launch { keepPushing() }
}

/**
 * Also when push is turned on. It ends by itself when no account uses it any more. When it has ended and an account
 * wants it, it was turned off and on faster than this could see. Never returns.
 */
suspend fun Graph.keepPushing() {
    val wanted = db.accounts().observeAll().map { accounts -> accounts.filter { it.push && !it.pushRefused }.map { it.id } }
    combine(wanted, push.running) { accounts, running -> accounts to running }.distinctUntilChanged()
        .collect { (accounts, running) -> if (accounts.isNotEmpty() && !running) startPush() }
}

private fun network(manager: ConnectivityManager): Flow<Long?> = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            trySend(network.networkHandle.takeIf { capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) })
        }

        override fun onLost(network: Network) {
            trySend(null)
        }
    }
    trySend(manager.activeNetwork?.networkHandle)
    manager.registerDefaultNetworkCallback(callback)
    awaitClose { manager.unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
