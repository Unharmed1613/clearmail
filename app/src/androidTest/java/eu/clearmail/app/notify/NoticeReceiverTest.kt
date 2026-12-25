package eu.clearmail.app.notify

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.WorkManagerTestInitHelper
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.ui.TestApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

/** The buttons of a notification, by the very intents that are in it. */
@RunWith(AndroidJUnit4::class)
class NoticeReceiverTest {
    private val app = TestApp()
    private val box = app.servers.of(A)
    private val manager = WorkManager.getInstance(app.context)
    private var account = 0L

    @After
    fun tearDown() = app.close()

    private fun test(count: Int, block: suspend () -> Unit) = runBlocking(Dispatchers.Default) {
        app.use()
        account = app.addAccount(A)
        app.engine.refreshInboxes()
        repeat(count) { box.inbox += FakeMessage(it + 1L, receivedAt = System.currentTimeMillis()) }
        app.engine.refreshInbox(account)
        app.graph.announcer.update()
        box.log.clear()
        withTimeout(20_000) { block() }
    }

    private suspend fun id(uid: Long) = app.db.messages().idOf(app.db.folders().ofAccount(account).first { it.kind == FolderKind.INBOX }.id, uid)!!
    private fun press(action: NoticeAction, id: Long) = noticeIntent(app.context, action, id).send()
    private suspend fun until(what: suspend () -> Boolean) { while (!what()) delay(50) }
    private suspend fun shown() = app.db.messages().sharedInbox().first().map { it.subject }
    private fun requests(start: String) = box.log.filter { it.startsWith(start) }
    private suspend fun network() {
        val work = manager.getWorkInfosForUniqueWorkFlow("changes").first { infos -> infos.any { !it.state.isFinished } }.single()
        WorkManagerTestInitHelper.getTestDriver(app.context)!!.setAllConstraintsMet(work.id)
        manager.getWorkInfoByIdFlow(work.id).first { it?.state == WorkInfo.State.SUCCEEDED }
    }

    @Test
    fun archivedOfflineItIsGoneAtOnceAndMovesOnce() = test(2) {
        val id = id(1)
        box.failWith(MailProblem.NO_CONNECTION)
        press(NoticeAction.ARCHIVE, id)
        until { board() == listOf("Subject 2") }
        assertEquals(listOf("Subject 2"), shown())
        network()
        box.failWith(null)
        box.log.clear()
        app.engine.sendChanges()
        app.engine.refreshInbox(account)
        assertEquals(listOf("move INBOX [1] Archive"), requests("move"))
        assertNull(app.engine.moves.last.value)
    }

    private fun board() = app.board.subjects()

    @Test
    fun deletedTwiceItMovesOnceToTheTrash() = test(1) {
        val id = id(1)
        press(NoticeAction.DELETE, id)
        press(NoticeAction.DELETE, id)
        until { board().isEmpty() }
        delay(500) // the second one, too
        network()
        app.engine.sendChanges()
        assertEquals(listOf("move INBOX [1] Trash"), requests("move"))
        assertEquals(0, requests("delete").size)
    }

    @Test
    fun markedAsReadItStaysInTheInbox() = test(1) {
        press(NoticeAction.SEEN, id(1))
        until { board().isEmpty() }
        assertEquals(1, shown().size)
        network()
        assertEquals(true, box.inbox.single().flags.seen)
    }

    @Test
    fun theButtonsOfAMessageThatIsGoneDoNothing() = test(1) {
        for (action in NoticeAction.entries) press(action, 987_654)
        press(NoticeAction.DISMISS, id(1))
        until { board().isEmpty() }
        assertEquals(1, shown().size)
        assertEquals(false, box.inbox.single().flags.seen)
    }

    @Test
    fun withoutAnArchiveTheNotificationStays() {
        box.createsFolders = false
        test(1) {
            for (action in listOf(NoticeAction.ARCHIVE, NoticeAction.DELETE)) press(action, id(1))
            delay(1_000)
            assertEquals(listOf("Subject 1"), board())
            assertEquals(1, shown().size)
            press(NoticeAction.DISMISS, id(1))
            until { board().isEmpty() }
        }
    }

    @Test
    fun allOfAnAccountAreDismissedTogether() = test(3) {
        press(NoticeAction.DISMISS_ACCOUNT, account)
        until { board().isEmpty() }
        app.graph.announcer.update()
        assertEquals(emptyList<String>(), board())
        assertEquals(3, shown().size)
    }
}
