package eu.clearmail.app.ui

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.testing.WorkManagerTestInitHelper
import eu.clearmail.app.App
import eu.clearmail.app.Graph
import eu.clearmail.app.MainActivity
import eu.clearmail.app.compose.ContactSearch
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.Settings
import eu.clearmail.app.data.testDb
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.notify.FakeNoticeBoard
import eu.clearmail.app.push.FakeLimits
import eu.clearmail.app.push.FakePushHost
import eu.clearmail.app.setup.AccountCheck
import eu.clearmail.app.setup.CheckResult
import eu.clearmail.app.setup.Lookup
import eu.clearmail.app.setup.builtInProvider
import eu.clearmail.app.sync.FakeCredentials
import eu.clearmail.app.sync.FakeMailSender
import eu.clearmail.app.sync.FakeServers
import eu.clearmail.app.sync.SyncEngine
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking

/** The real screens on an empty database and invented servers. What the installed app has stored is not touched. */
class TestApp {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    val context = instrumentation.targetContext
    private val root = File(context.cacheDir, "ui-test-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val db = testDb()
    val files = BodyFiles(File(context.filesDir, "mail/${root.name}"))
    val outgoingFiles = OutgoingFiles(File(root, "outgoing"))
    val credentials = FakeCredentials()
    val servers = FakeServers()
    val online = MutableStateFlow(true)
    val settings = Settings(PreferenceDataStoreFactory.create(scope = scope) { File(root, "settings.preferences_pb") })
    var lookup: suspend (String) -> Lookup = { builtInProvider(it) ?: Lookup.Unknown }
    var check = AccountCheck { _, _, _ -> CheckResult(null, false, null) }
    var contacts = ContactSearch { emptyList() }
    val sender = FakeMailSender()
    val board = FakeNoticeBoard()
    val pushHost = FakePushHost()
    val limits = FakeLimits()
    val ai = FakeAiClient()
    val unsubscribe = FakeUnsubscribeClient()

    /** So often the app wanted push to run. A test that needs it runs it. */
    val pushStarts = AtomicInteger()
    val engine = SyncEngine(db, files, outgoingFiles, credentials, servers)
    val graph = Graph(db, files, outgoingFiles, credentials, settings, engine, { lookup(it) }, { i, o, p -> check.check(i, o, p) }, sender, { contacts.find(it) }, context, online.map { if (it) 1L else null }, board, pushHost, limits, ai, unsubscribe, { pushStarts.incrementAndGet(); true })

    init {
        // Work of the tests must not end up in the real queue of the installed app.
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
    }

    /** The password manager of the emulator must not offer to save invented passwords, and its window would cover the app. */
    private val withoutAutofill = object : NoCallbacks() {
        override fun onActivityCreated(activity: Activity, state: Bundle?) {
            activity.window.decorView.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        }
    }.also { (context.applicationContext as App).registerActivityLifecycleCallbacks(it) }

    var scenario: ActivityScenario<MainActivity>? = null
        private set

    /** Workers and new screens work with this instead of the real data. */
    fun use() {
        (context.applicationContext as App).graph = graph
    }

    fun launch(intent: Intent = Intent(context, MainActivity::class.java)): ActivityScenario<MainActivity> {
        use()
        return ActivityScenario.launch<MainActivity>(intent).also { scenario = it }
    }

    /** As when the phone is turned. */
    fun recreate() {
        scenario!!.recreate()
    }

    fun close() {
        scenario?.close()
        (context.applicationContext as App).unregisterActivityLifecycleCallbacks(withoutAutofill)
        // What is still running must not find the database closed.
        runBlocking { for (it in setOf(graph.scope, scope)) it.coroutineContext.job.cancelAndJoin() }
        db.close()
        root.deleteRecursively()
        File(context.filesDir, "mail/${root.name}").deleteRecursively()
    }

    fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    suspend fun idsShownIn(folderId: Long) = db.messages().inFolder(folderId).first().map { it.id }

    fun addAccount(email: String): Long = runBlocking {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, email)
        engine.addAccount(Account(email = email, incoming = server, outgoing = server), "secret")
    }
}

private open class NoCallbacks : Application.ActivityLifecycleCallbacks {
    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityResumed(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
