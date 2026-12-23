package eu.clearmail.app.sync

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.compose.DraftMaker
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.Settings
import eu.clearmail.app.data.testDb
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

/** Everything about writing, without screens, on an empty database and invented servers. */
class TestMail {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.cacheDir, "mail-test-${System.nanoTime()}")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile var now = 1_000_000L
    val db = testDb()
    val dao = db.outgoing()
    val files = OutgoingFiles(File(root, "outgoing"))
    val bodies = BodyFiles(File(root, "mail"))
    val credentials = FakeCredentials()
    val servers = FakeServers()
    val sender = FakeMailSender()
    val settings = Settings(PreferenceDataStoreFactory.create(scope = scope) { File(root, "settings.preferences_pb") })
    val scheduled = CopyOnWriteArrayList<Long>()
    val engine = SyncEngine(db, bodies, files, credentials, servers) { now }
    val drafts = Drafts(db, files, engine)
    val maker = DraftMaker(db, files, bodies, engine, context) { now }
    var outbox = newOutbox()

    /** Another one on the same data is what the next start of the app sees. */
    fun newOutbox() = Outbox(db, files, credentials, sender, engine, settings, { scheduled += it }) { now }

    fun close() {
        scope.cancel()
        db.close()
        root.deleteRecursively()
    }

    fun test(block: suspend () -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(20_000) { block() } }

    /** An account whose folders are known. */
    suspend fun account(email: String): Long {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, email)
        val id = engine.addAccount(Account(email = email, incoming = server, outgoing = server), "secret")
        engine.refreshInboxes()
        return id
    }

    /** A draft the user has written. */
    suspend fun draft(accountId: Long, subject: String = "Hello", to: String = "anna@example.org", text: String = "Text"): Long =
        maker.new(accountId).also { write(it, subject, to, text) }

    suspend fun write(id: Long, subject: String = "Hello", to: String = "anna@example.org", text: String = "Text") {
        check(dao.write(id, to, "", "", subject, text, ++now) == 1)
    }

    /** Submitted, and the time to undo is over. */
    suspend fun submitted(accountId: Long, subject: String = "Hello"): Long {
        val id = draft(accountId, subject)
        check(outbox.submit(id) == null)
        now += 10_000
        return id
    }

    suspend fun state(id: Long) = dao.get(id)?.state
    suspend fun folder(accountId: Long, kind: FolderKind) = db.folders().ofAccount(accountId).single { it.kind == kind }
    suspend fun messageId(accountId: Long, uid: Long, kind: FolderKind = FolderKind.INBOX) =
        db.messages().idOf(folder(accountId, kind).id, uid)

    fun onServer(email: String, folder: String): List<FakeMessage> = servers.of(email).folders.getValue(folder)
    fun filesOnDisk() = File(root, "outgoing").walkTopDown().count { it.isFile }
}
