package eu.clearmail.app.ui

import androidx.annotation.StringRes
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.App
import eu.clearmail.app.Graph
import eu.clearmail.app.MainActivity
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.Settings
import eu.clearmail.app.data.testDb
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.setup.AccountCheck
import eu.clearmail.app.setup.CheckResult
import eu.clearmail.app.setup.Lookup
import eu.clearmail.app.setup.builtInProvider
import eu.clearmail.app.sync.FakeCredentials
import eu.clearmail.app.sync.FakeServers
import eu.clearmail.app.sync.SyncEngine
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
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
    val engine = SyncEngine(db, files, outgoingFiles, credentials, servers)
    val graph = Graph(db, files, outgoingFiles, credentials, settings, engine, { lookup(it) }, { i, o, p -> check.check(i, o, p) }, online)

    private var scenario: ActivityScenario<MainActivity>? = null

    fun launch(): ActivityScenario<MainActivity> {
        (context.applicationContext as App).graph = graph
        return ActivityScenario.launch(MainActivity::class.java).also { scenario = it }
    }

    fun close() {
        scenario?.close()
        scope.cancel()
        db.close()
        root.deleteRecursively()
        File(context.filesDir, "mail/${root.name}").deleteRecursively()
    }

    fun text(@StringRes id: Int, vararg args: Any): String = context.getString(id, *args)

    fun addAccount(email: String): Long = runBlocking {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, email)
        engine.addAccount(Account(email = email, incoming = server, outgoing = server), "secret")
    }
}
