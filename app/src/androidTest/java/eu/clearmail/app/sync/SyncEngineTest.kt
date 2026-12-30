package eu.clearmail.app.sync

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.testDb
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.AttachmentInfo
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.data.CredentialStore
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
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
private val PDF = AttachmentInfo("2", "a.pdf", "application/pdf", "base64", 100, null, false)
private fun image(section: String, id: String, size: Long = 100) = AttachmentInfo(section, "i.png", "image/png", "base64", size, id, true)

@RunWith(AndroidJUnit4::class)
class SyncEngineTest {
    private val db = testDb()
    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "sync-test-${System.nanoTime()}")
    private val files = BodyFiles(root)
    private val outgoingFiles = OutgoingFiles(File(root, "outgoing"))
    private val credentials = FakeCredentials()
    private val servers = FakeServers()
    private var now = 1_000_000L
    private val engine = SyncEngine(db, files, outgoingFiles, credentials, servers) { now }

    @After
    fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private suspend fun add(email: String): Long {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, email)
        return engine.addAccount(Account(email = email, incoming = server, outgoing = server), "secret")
    }

    private suspend fun inbox(accountId: Long) = db.folders().ofAccount(accountId).single { it.kind == FolderKind.INBOX }
    private suspend fun shared() = db.messages().sharedInbox().first()
    private suspend fun problem(accountId: Long) = db.accounts().get(accountId)!!.problem
    private suspend fun pending(accountId: Long) = db.pending().ofAccount(accountId)
    private fun filesOnDisk() = root.walkTopDown().filter { it.isFile }.count()
    private fun test(block: suspend () -> Unit) = runBlocking(Dispatchers.Default) { withTimeout(20_000) { block() } }

    @Test
    fun oneAccountWithAProblemDoesNotStopTheOther() = test {
        val a = add(A)
        val b = add(B)
        servers.of(A).inbox += FakeMessage(1, "old a")
        engine.refreshInboxes()

        servers.of(A).inbox += FakeMessage(2, "new a")
        servers.of(B).inbox += FakeMessage(3, "new b")
        servers.of(A).failWith(MailProblem.SIGN_IN)
        engine.refreshInboxes()

        assertEquals(listOf("new b", "old a"), shared().map { it.subject })
        assertEquals(MailProblem.SIGN_IN, problem(a))
        assertNull(problem(b))
        assertTrue(engine.running.value.isEmpty())
    }

    @Test
    fun problemsDeleteNothingAndPassWithTheNextFetch() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1)
        engine.refreshInboxes()
        for (problem in listOf(MailProblem.CERTIFICATE, MailProblem.NO_CONNECTION, MailProblem.SERVER)) {
            servers.of(A).failWith(problem)
            engine.refreshInboxes()
            assertEquals(problem, problem(a))
            assertEquals(1, shared().size)
        }
        servers.of(A).failWith(null)
        engine.refreshInboxes()
        assertNull(problem(a))
    }

    @Test
    fun workBesidesTheFetchDoesNotStopIt() = test {
        val a = add(A)
        for ((uid, problem) in listOf(MailProblem.SERVER, MailProblem.NO_SPACE, MailProblem.MESSAGE_GONE).withIndex()) {
            servers.of(A).inbox += FakeMessage(uid + 1L)
            engine.whileConnected = { _, _ -> throw MailException(problem) }
            engine.refreshInboxes()
            assertNull(problem(a))
            assertEquals(uid + 1, shared().size)
        }
        engine.whileConnected = { _, _ -> throw MailException(MailProblem.NO_CONNECTION) }
        engine.refreshInboxes()
        assertEquals(MailProblem.NO_CONNECTION, problem(a))
    }

    @Test
    fun missingFoldersAreCreatedOnceButNeverOneForSpam() = test {
        val a = add(A)
        engine.refreshInboxes()
        engine.refreshInboxes()
        assertEquals(setOf(FolderKind.INBOX, FolderKind.SENT, FolderKind.DRAFTS, FolderKind.ARCHIVE, FolderKind.TRASH), db.folders().ofAccount(a).map { it.kind }.toSet())
        assertEquals(4, servers.of(A).log.count { it.startsWith("createFolder") })

        val b = add(B)
        servers.of(B).createsFolders = false
        servers.of(B).inbox += FakeMessage(1)
        engine.refreshInboxes()
        assertNull(problem(b))
        assertEquals(1, shared().size)
    }

    @Test
    fun aRejectedPasswordIsNotTriedForOtherWork() = test {
        val a = add(A)
        servers.of(A).failWith(MailProblem.SIGN_IN)
        assertEquals(MailProblem.SIGN_IN, engine.onServer(a) { it.folders() })
        assertEquals(MailProblem.SIGN_IN, problem(a))
        assertEquals(MailProblem.SIGN_IN, engine.onServer(a) { it.folders() })
        assertEquals(1, servers.of(A).opened.get())
    }

    @Test
    fun aMissingPasswordIsASignInProblem() = test {
        val a = add(A)
        credentials.passwords.clear()
        engine.refreshInboxes()
        assertEquals(MailProblem.SIGN_IN, problem(a))
        assertEquals(0, servers.of(A).opened.get())
    }

    @Test
    fun aFlagChangedOfflineReachesTheServerLater() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1)
        engine.refreshInboxes()
        val id = shared().single().id
        servers.of(A).failWith(MailProblem.NO_CONNECTION)

        engine.setFlag(setOf(id), MessageFlag.SEEN, true)
        engine.sendChanges()
        engine.refreshInboxes()
        assertTrue(shared().single().seen)
        assertEquals(1, pending(a).size)

        servers.of(A).failWith(null)
        engine.refreshInboxes()
        assertTrue(servers.of(A).inbox.single().flags.seen)
        assertTrue(shared().single().seen)
        assertEquals(0, pending(a).size)
    }

    @Test
    fun changesCanBeSentWithoutAFetch() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1)
        engine.refreshInboxes()
        engine.setFlag(setOf(shared().single().id), MessageFlag.FLAGGED, true)
        servers.of(A).log.clear()

        engine.sendChanges()

        assertEquals(listOf("setFlag INBOX [1] FLAGGED true"), servers.of(A).log.toList())
        assertEquals(0, pending(a).size)
    }

    @Test
    fun aChangeForAMissingMessageIsDropped() = test {
        val a = add(A)
        servers.of(A).inbox += listOf(FakeMessage(1), FakeMessage(2))
        engine.refreshInboxes()
        engine.setFlag(shared().map { it.id }.toSet(), MessageFlag.SEEN, true)
        servers.of(A).inbox.removeAll { it.uid == 1L }

        engine.refreshInboxes()

        assertNull(problem(a))
        assertEquals(0, pending(a).size)
        assertTrue(servers.of(A).inbox.single().flags.seen)
        assertEquals(1, shared().size)
    }

    @Test
    fun aNewValidityReplacesMessagesAndFiles() = test {
        val a = add(A)
        servers.of(A).inbox += listOf(FakeMessage(1), FakeMessage(2))
        engine.refreshInboxes()
        val old = shared().map { it.id }
        assertTrue(old.all { files.read(it) != null })

        servers.of(A).uidValidity = 8
        servers.of(A).inbox.clear()
        servers.of(A).inbox += FakeMessage(1, "again")
        engine.refreshInboxes()

        assertEquals(listOf("again"), shared().map { it.subject })
        assertTrue(old.all { files.read(it) == null })
        assertEquals(8L, inbox(a).uidValidity)
    }

    @Test
    fun afterAnInterruptionOnlyTheRestIsFetched() = test {
        val a = add(A)
        servers.of(A).inbox += (1L..120L).map { FakeMessage(it) }
        var blocks = 0
        servers.of(A).before = { if (it.startsWith("headers") && ++blocks == 2) throw MailException(MailProblem.NO_CONNECTION) }
        engine.refreshInboxes()
        assertEquals((71L..120L).toList().reversed(), shared().map { it.receivedAt })
        assertNull(inbox(a).fetchedAt)

        servers.of(A).before = {}
        servers.of(A).log.clear()
        engine.refreshInboxes()

        assertEquals(120, shared().size)
        assertEquals(
            listOf((70L downTo 21L).toList(), (20L downTo 1L).toList()).map { "headers INBOX $it" },
            servers.of(A).log.filter { it.startsWith("headers") },
        )
        assertNotNull(inbox(a).fetchedAt)
    }

    @Test
    fun removingAnAccountWhileItIsFetchedLeavesNothing() = test {
        val a = add(A)
        servers.of(A).inbox += (1L..5L).map { FakeMessage(it) }
        val reached = CompletableDeferred<Unit>()
        servers.of(A).before = {
            if (it == "body INBOX 3") {
                reached.complete(Unit)
                CompletableDeferred<Unit>().await()
            }
        }
        val fetch = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { engine.refreshInboxes() }
        reached.await()

        engine.removeAccount(a)
        fetch.join()

        assertEquals(0, db.accounts().all().size)
        assertEquals(0, shared().size)
        assertEquals(0, filesOnDisk())
        assertTrue(credentials.passwords.isEmpty())
        assertTrue(engine.running.value.isEmpty())
    }

    @Test
    fun aRejectedPasswordIsNotSentAgainWithEachChange() = test {
        val a = add(A)
        servers.of(A).inbox += (1L..3L).map { FakeMessage(it) }
        engine.refreshInboxes()
        servers.of(A).failWith(MailProblem.SIGN_IN)
        val before = servers.of(A).opened.get()

        for (message in shared()) {
            engine.setFlag(setOf(message.id), MessageFlag.SEEN, true)
            engine.sendChanges()
        }

        assertEquals(1, servers.of(A).opened.get() - before)
        assertEquals(MailProblem.SIGN_IN, problem(a))
        assertEquals(3, pending(a).size)
    }

    @Test
    fun aChangeDoesNotReachAnotherMessageOfARebuiltMailbox() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1, "Old")
        engine.refreshInboxes()
        engine.setFlag(setOf(shared().single().id), MessageFlag.FLAGGED, true)
        servers.of(A).uidValidity = 8
        servers.of(A).inbox.clear()
        servers.of(A).inbox += FakeMessage(1, "New")

        engine.refreshInboxes()

        assertFalse(servers.of(A).inbox.single().flags.flagged)
        assertEquals(listOf("New"), shared().map { it.subject })
        assertNotNull(files.read(shared().single().id))
    }

    @Test
    fun filesWithoutAMessageAreRemoved() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1)
        engine.refreshInboxes()
        files.write(4711, null, "left over")

        engine.removeStrayFiles()

        assertNull(files.read(4711))
        assertNotNull(files.read(shared().single().id))
    }

    @Test
    fun anotherMailboxStartsAfresh() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1, "Old mailbox")
        engine.refreshInboxes()
        servers.of(B).inbox += FakeMessage(1, "New mailbox")
        val old = db.accounts().get(a)!!

        engine.changeServers(a, old.incoming.copy(port = 143, security = Security.STARTTLS), old.outgoing)
        assertEquals(listOf("Old mailbox"), shared().map { it.subject })

        engine.changeServers(a, old.incoming.copy(username = B), old.outgoing)
        assertEquals(0, shared().size)
        assertEquals(0, filesOnDisk())
        engine.refreshInboxes()
        assertEquals(listOf("New mailbox"), shared().map { it.subject })
    }

    /** Whatever interrupts it: the new password never stands beside the old server. */
    @Test
    fun theNewPasswordComesAfterTheNewServer() = test {
        val a = add(A)
        val steps = mutableListOf<String>()
        val watched = object : CredentialStore by credentials {
            override suspend fun put(accountId: Long, password: String) {
                steps += "put at ${db.accounts().get(accountId)!!.incoming.host}"
                credentials.put(accountId, password)
            }
            override suspend fun remove(accountId: Long) {
                steps += "remove at ${db.accounts().get(accountId)!!.incoming.host}"
                credentials.remove(accountId)
            }
        }
        val old = db.accounts().get(a)!!
        SyncEngine(db, files, outgoingFiles, watched, servers) { now }
            .changeServers(a, old.incoming.copy(host = "new.example.org"), old.outgoing, "new password")
        assertEquals(listOf("remove at ${old.incoming.host}", "put at new.example.org"), steps)
        assertEquals("new password", credentials.passwords[a])
    }

    @Test
    fun aFetchWithTheOldPasswordDoesNotSpoilTheNewOne() = test {
        val a = add(A)
        val reached = CompletableDeferred<Unit>()
        servers.of(A).before = {
            reached.complete(Unit)
            kotlinx.coroutines.delay(300)
            throw MailException(MailProblem.SIGN_IN)
        }
        val fetch = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { engine.refreshInboxes() }
        reached.await()
        engine.changePassword(a, "new")
        fetch.join()
        assertNull(problem(a))
        assertEquals("new", credentials.passwords[a])
    }

    @Test
    fun aBodyThatArrivesAfterItsAccountIsGoneIsNotKept() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1, size = 1_000_000)
        engine.refreshInboxes()
        val id = shared().single().id
        val reached = CompletableDeferred<Unit>()
        val go = CompletableDeferred<Unit>()
        servers.of(A).before = {
            if (it.startsWith("body")) {
                reached.complete(Unit)
                go.await()
            }
        }
        val load = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { engine.loadBody(id) }
        reached.await()
        engine.removeAccount(a)
        go.complete(Unit)
        load.join()
        assertEquals(0, filesOnDisk())
    }

    @Test
    fun twoFetchesAtTheSameTimeAreOne() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1)
        val go = CompletableDeferred<Unit>()
        servers.of(A).before = { go.await() }
        val scope = kotlinx.coroutines.CoroutineScope(Dispatchers.Default)
        val first = scope.launch { engine.refreshInboxes() }
        engine.running.first { it.isNotEmpty() }
        val second = scope.launch { engine.refreshInboxes() }
        kotlinx.coroutines.delay(200)
        go.complete(Unit)
        first.join()
        second.join()
        assertEquals(1, servers.of(A).opened.get())
        assertEquals(1, servers.of(A).closed.get())

        engine.refreshInboxes()
        assertEquals(2, servers.of(A).opened.get())
    }

    @Test
    fun aCancelledFetchDoesNotCountForTheNextOne() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1)
        val never = CompletableDeferred<Unit>()
        servers.of(A).before = { never.await() }
        val first = kotlinx.coroutines.CoroutineScope(Dispatchers.Default).launch { engine.refreshInboxes() }
        engine.running.first { it.isNotEmpty() }
        first.cancelAndJoin()
        servers.of(A).before = {}
        engine.refreshInboxes()
        assertEquals(1, shared().size)
    }

    @Test
    fun theNewestSmallMessagesAreLoadedAhead() = test {
        add(A)
        servers.of(A).inbox += (1L..60L).map { FakeMessage(it, size = if (it == 60L) 300 * 1024 else 1000, attachments = listOf(PDF)) }
        engine.refreshInboxes()
        val loaded = shared().filter { db.messages().get(it.id)!!.bodyLoaded }.map { it.receivedAt }
        assertEquals((59L downTo 11L).toList(), loaded)
        assertEquals("Text 59", shared()[1].preview)
        assertTrue(shared()[1].hasAttachments)
        assertTrue(servers.of(A).log.none { it.startsWith("download") })
    }

    @Test
    fun aBrokenMessageDoesNotStopTheOthers() = test {
        val a = add(A)
        servers.of(A).inbox += (1L..3L).map { FakeMessage(it) }
        servers.of(A).before = { if (it == "body INBOX 2") throw MailException(MailProblem.SERVER) }
        engine.refreshInboxes()
        assertNull(problem(a))
        assertEquals(listOf(true, false, true), shared().map { db.messages().get(it.id)!!.bodyLoaded })
    }

    @Test
    fun embeddedImagesComeWithTheBody() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(
            1, size = 1_000_000, html = "<img src='cid:one'><img src=\"cid:big\"><img src='cid:broken'>",
            attachments = listOf(image("2", "one"), image("3", "big", size = 6_000_000), image("4", "broken"), image("5", "unused")),
        )
        engine.refreshInboxes()
        val id = shared().single().id
        servers.of(A).before = { if (it == "download INBOX 1 4") throw MailException(MailProblem.SERVER) }

        assertNull(engine.loadBody(id))

        val attachments = db.messages().attachments(id).associateBy { it.section }
        assertEquals(setOf("2"), attachments.filterValues { it.loaded }.keys)
        assertEquals("content of 2", files.attachment(id, attachments.getValue("2").id).readText())
        // No text points to it, so it has to be reachable as an attachment.
        assertFalse(attachments.getValue("5").inline)
        assertTrue(shared().single().hasAttachments)
        assertNotNull(files.read(id))
        assertEquals(2, filesOnDisk())
    }

    @Test
    fun aLoadedBodyIsNotLoadedAgain() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1)
        engine.refreshInboxes()
        servers.of(A).failWith(MailProblem.NO_CONNECTION)
        assertNull(engine.loadBody(shared().single().id))
    }

    @Test
    fun problemsWithOneMessageAreNotTheAccountsProblem() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1, size = 1_000_000, attachments = listOf(PDF))
        engine.refreshInboxes()
        val id = shared().single().id
        servers.of(A).inbox.clear()
        assertEquals(MailProblem.MESSAGE_GONE, engine.loadBody(id))
        assertNull(problem(a))
    }

    @Test
    fun anAttachmentIsWholeOrMissing() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1, attachments = listOf(PDF))
        engine.refreshInboxes()
        val id = shared().single().id
        val attachment = db.messages().attachments(id).single().id

        servers.of(A).before = { if (it.startsWith("download")) throw MailException(MailProblem.NO_SPACE) }
        assertEquals(MailProblem.NO_SPACE, engine.loadAttachment(attachment))
        assertNull(problem(a))
        assertEquals(1, filesOnDisk())
        assertFalse(db.messages().attachment(attachment)!!.loaded)

        servers.of(A).before = {}
        assertNull(engine.loadAttachment(attachment))
        assertEquals("content of 2", files.attachment(id, attachment).readText())
        assertTrue(db.messages().attachment(attachment)!!.loaded)
    }

    @Test
    fun anAttachmentLoadedTwiceAtOnceIsWholeBothTimes() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1, attachments = listOf(PDF))
        engine.refreshInboxes()
        val id = shared().single().id
        val attachment = db.messages().attachments(id).single().id
        val gates = List(2) { CompletableDeferred<Unit>() }
        val begun = AtomicInteger()
        servers.of(A).before = { if (it.startsWith("download")) gates[begun.getAndIncrement()].await() }
        coroutineScope {
            val loads = List(2) { async { engine.loadAttachment(attachment) } }
            while (begun.get() < 2) delay(10)
            for (gate in gates) {
                gate.complete(Unit)
                delay(200)
                assertEquals("content of 2", files.attachment(id, attachment).readText())
            }
            assertEquals(listOf(null, null), loads.awaitAll())
        }
        assertEquals(2, filesOnDisk())
    }

    @Test
    fun withoutAConnectionOlderMessagesAreNotAskedForLater() = test {
        val a = add(A)
        servers.of(A).inbox += (1L..450L).map { FakeMessage(it, size = 1_000_000) }
        engine.refreshInboxes()
        val limit = inbox(a).messageLimit
        for (start in listOf("", "window")) {
            servers.of(A).before = { if (it.startsWith(start)) throw MailException(MailProblem.NO_CONNECTION) }
            engine.loadOlder(inbox(a).id)
            assertEquals(limit, inbox(a).messageLimit)
        }
        servers.of(A).before = {}
        engine.refreshInboxes()
        assertEquals(200, shared().size)
        engine.loadOlder(inbox(a).id)
        assertEquals(400, shared().size)
    }

    @Test
    fun olderMessagesComeInSteps() = test {
        val a = add(A)
        servers.of(A).inbox += (1L..450L).map { FakeMessage(it, size = 1_000_000) }
        engine.refreshInboxes()
        assertEquals(200, shared().size)
        assertFalse(inbox(a).complete)
        engine.loadOlder(inbox(a).id)
        assertEquals(400, shared().size)
        assertFalse(inbox(a).complete)
        engine.loadOlder(inbox(a).id)
        assertEquals(450, shared().size)
        assertTrue(inbox(a).complete)
    }

    @Test
    fun foldersFollowTheServer() = test {
        val a = add(A)
        servers.of(A).folders["Work"] = mutableListOf(FakeMessage(1))
        engine.refreshInboxes()
        val work = db.folders().ofAccount(a).single { it.serverId == "Work" }
        engine.refreshFolder(work.id)
        engine.loadBody(db.messages().inFolder(work.id).first().single().id)
        assertEquals(1, filesOnDisk())

        // The list is asked for once a day.
        servers.of(A).folders.remove("Work")
        servers.of(A).log.clear()
        engine.refreshInboxes()
        assertFalse("folders" in servers.of(A).log)

        now += 25 * 60 * 60 * 1000
        engine.refreshInboxes()
        assertEquals(setOf("INBOX", "Sent", "Drafts", "Archive", "Trash"), db.folders().ofAccount(a).map { it.serverId }.toSet())
        assertEquals(0, filesOnDisk())
    }

    @Test
    fun anAddressIsAddedOnce() = test {
        add(A)
        var refused = false
        try {
            add(A)
        } catch (_: SQLiteConstraintException) {
            refused = true
        }
        assertTrue(refused)
        assertEquals(1, credentials.passwords.size)
    }

    @Test
    fun aNewPasswordClearsTheProblem() = test {
        val a = add(A)
        servers.of(A).failWith(MailProblem.SIGN_IN)
        engine.refreshInboxes()
        engine.changePassword(a, "new")
        assertNull(problem(a))
        assertEquals("new", credentials.passwords[a])
    }

    @Test
    fun aFlagSetDuringAFetchIsNotLost() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1)
        engine.refreshInboxes()
        val id = shared().single().id
        // The server answers with its old flags after the user has changed them.
        servers.of(A).before = { if (it.startsWith("window")) engine.setFlag(setOf(id), MessageFlag.SEEN, true) }
        engine.refreshInboxes()
        assertTrue(shared().single().seen)
        assertEquals(Flags(seen = false, flagged = false, answered = false), servers.of(A).inbox.single().flags)
        servers.of(A).before = {}
        engine.sendChanges()
        assertTrue(servers.of(A).inbox.single().flags.seen)
    }

    @Test
    fun theUsersOwnRepliesBelongToTheConversation() = test {
        val a = add(A)
        val box = servers.of(A)
        box.folders["Sent"] = mutableListOf(FakeMessage(9, messageId = "<reply@x>", inReplyTo = "<first@x>"))
        box.kinds["Sent"] = FolderKind.SENT
        box.inbox += listOf(FakeMessage(1, messageId = "<first@x>"), FakeMessage(2, messageId = "<other@x>"))

        engine.refreshInbox(a)

        val conversations = db.messages().allIds().map { db.messages().get(it)!! }.groupBy({ it.conversationId }, { it.uid })
        assertEquals(setOf(setOf(1L, 9L), setOf(2L)), conversations.values.map { it.toSet() }.toSet())
        assertTrue(box.log.none { it.startsWith("body Sent") })
    }

    @Test
    fun aProblemWithTheSentFolderDoesNotStopTheFetch() = test {
        val a = add(A)
        servers.of(A).inbox += FakeMessage(1)
        servers.of(A).before = { if (it.startsWith("window Sent")) throw MailException(MailProblem.SERVER) }
        engine.refreshInbox(a)
        assertNull(problem(a))
        assertEquals(1, shared().size)
    }

    @Test
    fun howANewsletterCanBeEndedIsKept() = test {
        add(A)
        servers.of(A).inbox += FakeMessage(1, unsubscribe = "<https://n.example.org/u>", unsubscribePost = "List-Unsubscribe=One-Click")
        servers.of(A).inbox += FakeMessage(2)
        engine.refreshInboxes()
        val kept = shared().map { db.messages().get(it.id)!! }.associateBy { it.uid }
        assertEquals("<https://n.example.org/u>", kept.getValue(1).unsubscribe)
        assertEquals("List-Unsubscribe=One-Click", kept.getValue(1).unsubscribePost)
        assertNull(kept.getValue(2).unsubscribe)
        db.messages().setUnsubscribed(kept.getValue(1).id, 5)
        assertEquals(5L, db.messages().get(kept.getValue(1).id)!!.unsubscribedAt)
    }
}
