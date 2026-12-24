package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.PendingChange
import eu.clearmail.app.data.testDb
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"
private const val B = "b@example.org"
private const val DAY = 24 * 60 * 60 * 1000L

@RunWith(AndroidJUnit4::class)
class ServerSearchTest {
    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "server-search-${System.nanoTime()}")
    private val db = testDb()
    private val files = BodyFiles(File(root, "mail"))
    private val servers = FakeServers()
    private var now = System.currentTimeMillis()
    private val engine = SyncEngine(db, files, OutgoingFiles(File(root, "outgoing")), FakeCredentials(), servers) { now }
    private val search = ServerSearch(db, engine)

    @After
    fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private suspend fun account(email: String): Long {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, email)
        return engine.addAccount(Account(email = email, incoming = server, outgoing = server), "secret")
    }

    /** 250 messages in the inbox, of which the phone knows the newest 200. */
    private suspend fun largeInbox(): Long {
        repeat(250) { servers.of(A).inbox += FakeMessage(it + 1L, if (it == 9) "Harbour" else "Subject ${it + 1}") }
        return account(A).also { engine.refreshInboxes() }
    }

    private suspend fun find(vararg words: String) = search.search(words.toList()).toList().groupBy { it.accountId }.mapValues { it.value.last() }
    private suspend fun folder(account: Long, kind: FolderKind = FolderKind.INBOX) = db.folders().ofAccount(account).first { it.kind == kind }.id
    private suspend fun list(account: Long, kind: FolderKind = FolderKind.INBOX) = db.messages().inFolder(folder(account, kind)).first().map { it.subject }

    @Test
    fun anOldMessageIsFoundAndStaysOutOfTheList() = runBlocking {
        val a = largeInbox()
        val hits = find("harbour").getValue(a)
        assertNull(hits.problem)
        assertFalse(hits.more)
        val row = db.search().rows(hits.messageIds.toList()).first().single()
        assertEquals("Harbour", row.message.subject)
        assertNotNull(row.message.conversationId)
        assertNull(engine.loadBody(row.message.id))
        assertFalse("Harbour" in list(a))
        assertEquals(1, db.search().search("harbour*", 10).first().size) // from now on the phone finds it as well
        engine.refreshInboxes()
        assertFalse("Harbour" in list(a))
        assertNotNull(db.messages().get(row.message.id))
        assertEquals(hits.messageIds, find("harbour").getValue(a).messageIds) // the same row again
    }

    @Test
    fun onceTheFolderReachesDownToItTheListHasItOnce() = runBlocking {
        val a = largeInbox()
        val id = find("harbour").getValue(a).messageIds.single()
        engine.loadOlder(folder(a))
        assertEquals(1, list(a).count { it == "Harbour" })
        assertEquals(250, list(a).size)
        assertNull(db.messages().get(id)!!.foundAt)
    }

    @Test
    fun aFoundMessageCanBeArchived() = runBlocking {
        val a = largeInbox()
        val id = find("harbour").getValue(a).messageIds.single()
        engine.moves.move(setOf(id), MoveKind.ARCHIVE)
        assertEquals(listOf("Harbour"), list(a, FolderKind.ARCHIVE))
        engine.sendChanges()
        assertEquals(listOf("Harbour"), list(a, FolderKind.ARCHIVE))
        assertEquals(listOf("Harbour"), servers.of(A).folders.getValue("Archive").map { it.subject })
    }

    @Test
    fun aRejectedPasswordDoesNotHoldUpTheOthers() = runBlocking {
        val a = account(A)
        val b = account(B)
        servers.of(B).inbox += FakeMessage(1, "Harbour")
        engine.refreshInboxes()
        servers.of(A).failWith(MailProblem.SIGN_IN)
        val hits = find("harbour")
        assertEquals(MailProblem.SIGN_IN, hits.getValue(a).problem)
        assertNull(hits.getValue(b).problem)
        assertEquals(1, hits.getValue(b).messageIds.size)
    }

    @Test
    fun afterBreakingOffAFetchWorks() = runBlocking {
        val a = account(A)
        engine.refreshInboxes()
        val asked = CompletableDeferred<Unit>()
        servers.of(A).before = {
            if (it.startsWith("search")) {
                asked.complete(Unit)
                awaitCancellation()
            }
        }
        val job = launch { search.search(listOf("harbour")).toList() }
        asked.await()
        job.cancelAndJoin()
        servers.of(A).inbox += FakeMessage(1, "New")
        withTimeout(5_000) { engine.refreshInboxes() }
        assertEquals(listOf("New"), list(a))
    }

    @Test
    fun spamTrashAndDraftsAreNotAsked() = runBlocking {
        val a = account(A)
        val mailbox = servers.of(A)
        for ((name, kind) in listOf("Junk" to FolderKind.SPAM, "Trash" to FolderKind.TRASH, "Drafts" to FolderKind.DRAFTS, "Zoo" to FolderKind.OTHER, "Sent" to FolderKind.SENT)) {
            mailbox.folders[name] = mutableListOf(FakeMessage(1, "Harbour in $name", messageId = "<$name@example.org>"))
            mailbox.kinds[name] = kind
        }
        engine.refreshInboxes()
        mailbox.log.clear()
        assertEquals(2, find("harbour").getValue(a).messageIds.size)
        assertEquals(listOf("INBOX", "Sent", "Archive", "Zoo"), mailbox.log.filter { it.startsWith("search") }.map { it.split(" ")[1] })
    }

    @Test
    fun ofManyHitsTheNewestCome() = runBlocking {
        repeat(300) { servers.of(A).inbox += FakeMessage(it + 1L, if (it < 60) "Harbour $it" else "Other") }
        val a = account(A)
        engine.refreshInboxes()
        val hits = find("harbour").getValue(a)
        assertTrue(hits.more)
        assertEquals(50, hits.messageIds.size)
        assertTrue(servers.of(A).inbox[59].uid in hits.messageIds.map { db.messages().get(it)!!.uid })
    }

    @Test
    fun oneFolderThatDoesNotAnswerIsSkipped() = runBlocking {
        val a = account(A)
        servers.of(A).inbox += FakeMessage(1, "Harbour")
        servers.of(A).folders["Zoo"] = mutableListOf(FakeMessage(1, "Harbour in the zoo", messageId = "<zoo@example.org>"))
        engine.refreshInboxes()
        servers.of(A).before = { if (it.startsWith("search INBOX")) throw MailException(MailProblem.SERVER) }
        val hits = find("harbour").getValue(a)
        assertNull(hits.problem)
        assertEquals(1, hits.messageIds.size)
    }

    @Test
    fun aSearchNoFolderAnswersIsNotAnEmptyResult() = runBlocking {
        val a = account(A)
        engine.refreshInboxes()
        servers.of(A).before = { if (it.startsWith("search")) throw MailException(MailProblem.SERVER) }
        assertEquals(MailProblem.SERVER, find("harbour").getValue(a).problem)
    }

    @Test
    fun aRebuiltFolderIsFetchedAnew() = runBlocking {
        val a = largeInbox()
        servers.of(A).uidValidity = 77
        servers.of(A).inbox.clear()
        servers.of(A).inbox += FakeMessage(1, "Harbour anew")
        val id = find("harbour").getValue(a).messageIds.single()
        assertEquals("Harbour anew", db.messages().get(id)!!.subject)
        assertEquals(listOf("Harbour anew"), list(a))
        assertEquals(77L, db.folders().get(folder(a))!!.uidValidity)
    }

    @Test
    fun afterAMonthWhatWasFoundGoesAgain() = runBlocking {
        repeat(250) { servers.of(A).inbox += FakeMessage(it + 1L, if (it < 3) "Harbour" else "Other") }
        val a = account(A)
        engine.refreshInboxes()
        val ids = find("harbour").getValue(a).messageIds.toList()
        engine.loadBody(ids[0])
        db.pending().put(PendingChange(messageId = ids[1], flag = MessageFlag.SEEN, value = true))
        engine.moves.move(setOf(ids[2]), MoveKind.ARCHIVE)
        now += 29 * DAY
        engine.tidyUp()
        assertEquals(3, ids.count { db.messages().get(it) != null })
        now += 2 * DAY
        engine.tidyUp()
        assertEquals(ids.drop(1), ids.filter { db.messages().get(it) != null })
        assertNull(files.read(ids[0]))
        assertEquals(200 + 1, list(a).size + list(a, FolderKind.ARCHIVE).size)
    }
}
