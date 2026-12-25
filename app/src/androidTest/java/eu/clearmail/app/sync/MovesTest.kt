package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MessageRow
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@RunWith(AndroidJUnit4::class)
class MovesTest {
    private val mail = TestMail()
    private val db = mail.db
    private val engine = mail.engine
    private val moves = engine.moves
    private val box = mail.servers.of(A)
    private var account = 0L

    @After
    fun tearDown() {
        engine.scope.cancel()
        mail.close()
    }

    /** An account with [count] messages in the inbox, all on the phone. */
    private fun test(count: Int = 1, block: suspend () -> Unit) = mail.test {
        repeat(count) { box.inbox += FakeMessage(it + 1L) }
        account = mail.account(A)
        box.log.clear()
        block()
    }

    private suspend fun shown(kind: FolderKind): List<MessageRow> = db.messages().inFolder(mail.folder(account, kind).id).first()
    private suspend fun ids() = shown(FolderKind.INBOX).map { it.id }.toSet()
    private fun onServer(folder: String) = mail.onServer(A, folder).map { it.subject }
    private fun moveRequests() = box.log.filter { it.startsWith("move") }
    private suspend fun returned() = withTimeoutOrNull(200) { moves.returned.first() }

    @Test
    fun whatIsArchivedOfflineReachesTheServerOnce() = test {
        val id = ids().single()
        box.failWith(MailProblem.NO_CONNECTION)

        assertEquals(emptySet<Long>(), moves.move(setOf(id), MoveKind.ARCHIVE))
        engine.sendChanges()
        engine.refreshInbox(account)

        assertEquals(0, shown(FolderKind.INBOX).size)
        assertEquals(0, db.messages().sharedInbox().first().size)
        assertEquals(id, shown(FolderKind.ARCHIVE).single().id)
        assertNull(engine.loadBody(id))
        val unread = db.folders().withUnread().first().associate { it.kind to it.unread }
        assertEquals(listOf(0, 1), listOf(unread[FolderKind.INBOX], unread[FolderKind.ARCHIVE]))

        box.failWith(null)
        box.log.clear()
        val next = SyncEngine(db, mail.bodies, mail.files, mail.credentials, mail.servers) { mail.now }
        next.refreshInbox(account)
        next.refreshInbox(account)
        assertEquals(listOf("move INBOX [1] Archive"), moveRequests())
        assertEquals(id, shown(FolderKind.ARCHIVE).single().id)
        assertEquals(listOf("Subject 1"), onServer("Archive"))
        next.scope.cancel()
    }

    @Test
    fun aLostAnswerLeavesTheMessageOnceInTheArchive() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.ARCHIVE)
        box.losesAnswers = true
        engine.sendChanges()
        assertEquals(id, shown(FolderKind.ARCHIVE).single().id)
        box.losesAnswers = false
        engine.refreshInbox(account)
        engine.refreshFolder(mail.folder(account, FolderKind.ARCHIVE).id)
        assertEquals(id, shown(FolderKind.ARCHIVE).single().id)
        assertEquals(0, shown(FolderKind.INBOX).size)
        assertEquals(0, db.moves().ofAccount(account).size)
        assertEquals(1, onServer("Archive").size)
    }

    @Test
    fun withoutTheNewNumberTheMessageIsLookedFor() = test {
        val id = ids().single()
        box.tellsUids = false
        moves.move(setOf(id), MoveKind.ARCHIVE)
        engine.sendChanges()
        assertEquals(id, shown(FolderKind.ARCHIVE).single().id)
        assertEquals(mail.onServer(A, "Archive").single().uid, db.messages().get(id)!!.uid)
    }

    @Test
    fun undoBeforeSendingAsksTheServerForNothing() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.TRASH)
        val moved = moves.last.value!!
        assertEquals(MoveKind.TRASH, moved.kind)
        assertTrue(moves.undo(moved))
        engine.sendChanges()
        assertEquals(setOf(id), ids())
        assertEquals(emptyList<String>(), moveRequests())
        assertNull(moves.last.value)
    }

    @Test
    fun undoAfterSendingBringsEverythingBack() = test {
        val id = ids().single()
        engine.setFlag(setOf(id), MessageFlag.FLAGGED, true)
        moves.move(setOf(id), MoveKind.ARCHIVE)
        engine.sendChanges()
        assertEquals(1, onServer("Archive").size)

        assertTrue(moves.undo(moves.last.value!!))
        assertEquals(setOf(id), ids())
        engine.sendChanges()

        assertEquals(listOf("Subject 1"), onServer("INBOX"))
        assertEquals(0, onServer("Archive").size)
        assertTrue(shown(FolderKind.INBOX).single().flagged)
        assertTrue(mail.onServer(A, "INBOX").single().flags.flagged)
        assertNotNull(mail.bodies.read(id))
        engine.refreshInbox(account)
        assertEquals(setOf(id), ids())
    }

    @Test
    fun undoWhileTheServerIsMoving() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.ARCHIVE)
        box.afterMove = {
            box.afterMove = {}
            assertTrue(moves.undo(moves.last.value!!))
        }
        engine.sendChanges()
        assertEquals(setOf(id), ids())
        engine.sendChanges()
        assertEquals(setOf(id), ids())
        assertEquals(1, onServer("INBOX").size)
        assertEquals(0, onServer("Archive").size)
    }

    /** The server moves the message to the trash, but its answer is lost, and meanwhile the user does [meanwhile]. */
    private suspend fun loseTheAnswer(id: Long, meanwhile: suspend () -> Unit) {
        moves.move(setOf(id), MoveKind.TRASH)
        box.losesAnswers = true
        box.afterMove = {
            box.afterMove = {}
            meanwhile()
        }
        engine.sendChanges()
        box.losesAnswers = false
        assertEquals(1, onServer("Trash").size)
    }

    @Test
    fun undoneWhileTheAnswerGetsLost() = test {
        val id = ids().single()
        loseTheAnswer(id) { assertTrue(moves.undo(moves.last.value!!)) }
        assertEquals(setOf(id), ids())
        engine.refreshInbox(account)
        engine.refreshInbox(account)
        assertEquals(setOf(id), ids())
        assertEquals(listOf(1, 0), listOf("INBOX", "Trash").map { onServer(it).size })
        assertEquals(0, db.moves().ofAccount(account).size)
    }

    @Test
    fun undoneAfterTheAnswerWasLost() = test {
        val id = ids().single()
        loseTheAnswer(id) {}
        assertTrue(moves.undo(moves.last.value!!))
        assertEquals(setOf(id), ids())
        engine.refreshInbox(account)
        assertEquals(setOf(id), ids())
        assertEquals(listOf(1, 0), listOf("INBOX", "Trash").map { onServer(it).size })
    }

    @Test
    fun anotherTargetAfterTheAnswerWasLost() = test(2) {
        val (first, second) = ids().toList()
        loseTheAnswer(first) {}
        moves.move(setOf(first), MoveKind.ARCHIVE)
        engine.refreshInbox(account)
        assertEquals(first, shown(FolderKind.ARCHIVE).single().id)
        assertEquals(listOf(1, 1, 0), listOf("INBOX", "Archive", "Trash").map { onServer(it).size })
        loseTheAnswer(second) {}
        moves.move(setOf(second), MoveKind.FOREVER)
        engine.refreshInbox(account)
        assertEquals(listOf(0, 1, 0), listOf("INBOX", "Archive", "Trash").map { onServer(it).size })
    }

    @Test
    fun undoneAfterARequestThatNeverArrived() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.TRASH)
        box.before = { if (it.startsWith("move")) throw MailException(MailProblem.NO_CONNECTION) }
        engine.sendChanges()
        box.failWith(null)
        assertTrue(moves.undo(moves.last.value!!))
        box.log.clear()
        engine.refreshInbox(account)
        assertEquals(setOf(id), ids())
        assertEquals(emptyList<String>(), moveRequests())
        assertEquals(0, db.moves().ofAccount(account).size)
    }

    @Test
    fun deletingForGoodInATrashThatWasNeverOpened() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.TRASH)
        engine.sendChanges()
        assertNull(mail.folder(account, FolderKind.TRASH).uidValidity)
        moves.move(setOf(id), MoveKind.FOREVER)
        engine.sendChanges()
        assertEquals(0, onServer("Trash").size)
        assertNull(returned())
    }

    @Test
    fun anotherMessageUnderTheSameNumberIsNotDeleted() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.TRASH)
        engine.sendChanges()
        val uid = mail.onServer(A, "Trash").single().uid
        box.folders.getValue("Trash").clear()
        box.folders.getValue("Trash") += FakeMessage(uid, "Another", messageId = "<another@example.org>")
        moves.move(setOf(id), MoveKind.FOREVER)
        engine.sendChanges()
        assertEquals(listOf("Another"), onServer("Trash"))
        assertEquals(1, returned())
    }

    @Test
    fun anotherTargetWhileTheServerIsMovingCounts() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.ARCHIVE)
        box.afterMove = {
            box.afterMove = {}
            moves.move(setOf(id), MoveKind.TRASH)
        }
        engine.sendChanges()
        engine.sendChanges()
        assertEquals(id, shown(FolderKind.TRASH).single().id)
        assertEquals(listOf(0, 0, 1), listOf("INBOX", "Archive", "Trash").map { onServer(it).size })
    }

    @Test
    fun aTargetThatIsGoneBringsTheMessageBack() = test {
        val id = ids().single()
        moves.move(setOf(id), MoveKind.TRASH)
        box.folders.remove("Trash")
        box.createsFolders = false
        mail.now += 25 * 60 * 60 * 1000
        engine.refreshInbox(account)
        assertEquals(setOf(id), ids())
        assertEquals(1, onServer("INBOX").size)
        assertTrue(box.log.none { it.startsWith("delete") })
    }

    @Test
    fun deletingForGood() = test(2) {
        val id = shown(FolderKind.INBOX).first().id
        moves.move(setOf(id), MoveKind.FOREVER)
        assertNull(moves.last.value)
        assertFalse(id in ids())
        engine.sendChanges()
        assertEquals(listOf("delete INBOX [2]"), box.log.toList())
        assertNull(db.messages().get(id))
        assertNull(mail.bodies.read(id))
        assertEquals(listOf("Subject 1"), onServer("INBOX"))
    }

    @Test
    fun inARebuiltMailboxNothingIsDeleted() = test {
        moves.move(ids(), MoveKind.FOREVER)
        box.uidValidity = 8
        engine.refreshInbox(account)
        assertEquals(1, onServer("INBOX").size)
        assertEquals(1, ids().size)
        assertEquals(0, db.moves().ofAccount(account).size)
    }

    @Test
    fun aRefusedMessageComesBackAndTheOthersMove() = test(3) {
        val refused = shown(FolderKind.INBOX).single { it.subject == "Subject 2" }.id
        box.before = { request -> if (request.startsWith("move") && "2" in request) throw MailException(MailProblem.SERVER) }
        moves.move(ids(), MoveKind.ARCHIVE)
        engine.sendChanges()
        assertEquals(setOf(refused), ids())
        assertEquals(2, shown(FolderKind.ARCHIVE).size)
        assertEquals(setOf("Subject 1", "Subject 3"), onServer("Archive").toSet())
        assertEquals(1, returned())
    }

    @Test
    fun aFlagSetBeforeGoesAlong() = test {
        val id = ids().single()
        box.failWith(MailProblem.NO_CONNECTION)
        engine.setFlag(setOf(id), MessageFlag.SEEN, true)
        moves.move(setOf(id), MoveKind.ARCHIVE)
        engine.sendChanges()
        box.failWith(null)
        engine.sendChanges()
        assertTrue(mail.onServer(A, "Archive").single().flags.seen)
    }

    @Test
    fun theSameMessageInTheTargetIsNotShownTwice() = test {
        // As with "All mail" at Gmail: the target has the message already and names its number.
        val archive = mail.folder(account, FolderKind.ARCHIVE).id
        box.folders.getValue("Archive") += FakeMessage(2, messageId = "<1@example.org>")
        engine.refreshFolder(archive)
        val id = ids().single()
        moves.move(setOf(id), MoveKind.ARCHIVE)
        box.tellsUids = false
        box.afterMove = { box.folders.getValue("Archive").removeAll { it.uid != 2L } }
        engine.sendChanges()
        assertEquals(id, shown(FolderKind.ARCHIVE).single().id)
        assertEquals(2L, db.messages().get(id)!!.uid)
    }

    @Test
    fun withoutSuchAFolderTheMessageStays() = test {
        assertEquals(ids(), moves.move(ids(), MoveKind.SPAM))
        assertNull(moves.last.value)
        assertEquals(1, ids().size)
    }

    @Test
    fun manyMessagesAtOnce() = mail.test {
        account = mail.account(A)
        val inbox = mail.folder(account, FolderKind.INBOX).id
        db.messages().insert((1L..1500L).map { eu.clearmail.app.data.messageRow(inbox, it) })
        val time = measureTimeMillis { moves.move(ids(), MoveKind.ARCHIVE) }
        assertTrue("$time ms", time < 5_000)
        assertEquals(1500, shown(FolderKind.ARCHIVE).size)
        assertTrue(moves.undo(moves.last.value!!))
        assertEquals(1500, ids().size)
    }

    @Test
    fun manyMovesShareAConnection() = test(20) {
        val opened = box.opened.get()
        for (id in ids()) {
            moves.move(setOf(id), MoveKind.ARCHIVE)
            engine.sendSoon()
            delay(100)
        }
        while (db.moves().ofAccount(account).isNotEmpty()) delay(100)
        assertEquals(1, box.opened.get() - opened)
        assertEquals(20, onServer("Archive").size)
    }

    @Test
    fun leavingTheAppSendsAtOnceButOnlyWhatIsThere() = test {
        val opened = box.opened.get()
        engine.sendNow()
        delay(300)
        assertEquals(opened, box.opened.get())
        moves.move(ids(), MoveKind.ARCHIVE)
        engine.sendSoon()
        engine.sendNow()
        kotlinx.coroutines.withTimeout(2_000) { while (onServer("Archive").isEmpty()) delay(50) }
    }

    @Test
    fun whatWasMovedInANotificationOffersNoUndo() = test {
        moves.move(ids(), MoveKind.ARCHIVE, offerUndo = false)
        assertEquals(0, shown(FolderKind.INBOX).size)
        assertNull(moves.last.value)
    }

    private fun withFolders(vararg names: String) = names.forEach { box.folders[it] = CopyOnWriteArrayList() }
    private suspend fun folder(name: String) = db.folders().ofAccount(account).single { it.serverId == name }.id
    private suspend fun shownIn(name: String) = db.messages().inFolder(folder(name)).first().map { it.id }

    @Test
    fun aMessageGoesToAnyFolderAndBack() {
        withFolders("Bills")
        test {
            val id = ids().single()
            assertEquals(emptySet<Long>(), moves.moveTo(setOf(id), folder("Bills")))
            assertEquals(emptySet<Long>(), ids())
            assertEquals(listOf(id), shownIn("Bills"))
            val moved = moves.last.value!!
            assertNull(moved.kind)
            assertEquals(folder("Bills"), moved.folderId)
            engine.sendChanges()
            assertEquals(listOf("Subject 1"), onServer("Bills"))
            assertTrue(moves.undo(moved))
            assertEquals(setOf(id), ids())
            engine.sendChanges()
            assertEquals(listOf("Subject 1"), onServer("INBOX"))
            assertEquals(emptyList<String>(), onServer("Bills"))
        }
    }

    @Test
    fun theLastFolderChosenCounts() {
        withFolders("Bills", "Travel")
        test {
            val id = ids().single()
            moves.moveTo(setOf(id), folder("Bills"))
            moves.moveTo(setOf(id), folder("Travel"))
            engine.sendChanges()
            assertEquals(listOf("move INBOX [1] Travel"), moveRequests())
            assertEquals(listOf(id), shownIn("Travel"))
        }
    }

    @Test
    fun aFolderDeletedOnTheServerGivesTheMessageBack() {
        withFolders("Bills")
        test {
            val id = ids().single()
            moves.moveTo(setOf(id), folder("Bills"))
            box.folders.remove("Bills")
            engine.refreshInbox(account)
            assertEquals(setOf(id), ids())
            assertEquals(0, db.moves().ofAccount(account).size)
            assertEquals(1, returned())
            assertEquals(listOf("Subject 1"), onServer("INBOX"))
        }
    }

    @Test
    fun aRefusedMoveToAFolderComesBack() {
        withFolders("Bills")
        test {
            val id = ids().single()
            moves.moveTo(setOf(id), folder("Bills"))
            box.before = { if (it.startsWith("move")) throw MailException(MailProblem.SERVER) }
            engine.sendChanges()
            assertEquals(setOf(id), ids())
            assertEquals(1, returned())
        }
    }

    @Test
    fun messagesOfAnotherAccountStay() {
        withFolders("Bills")
        test {
            mail.servers.of("b@example.org").inbox += FakeMessage(1)
            val other = mail.account("b@example.org")
            val theirs = db.messages().idsOfAccount(other).single()
            val mine = db.messages().idsOfAccount(account).single()
            assertEquals(setOf(theirs), moves.moveTo(setOf(mine, theirs), folder("Bills")))
            assertEquals(listOf(mine), shownIn("Bills"))
            assertEquals(1, moves.last.value!!.left)
            assertEquals(setOf(mine), moves.moveTo(setOf(mine), Long.MAX_VALUE))
        }
    }
}
