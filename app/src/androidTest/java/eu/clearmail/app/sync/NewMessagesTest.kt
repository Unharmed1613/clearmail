package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

/** Which messages a fetch takes for new. */
@RunWith(AndroidJUnit4::class)
class NewMessagesTest {
    private val mail = TestMail()
    private val db = mail.db
    private val engine = mail.engine
    private val box = mail.servers.of(A)
    private var account = 0L

    @After
    fun tearDown() {
        engine.scope.cancel()
        mail.close()
    }

    private fun test(count: Int = 3, block: suspend () -> Unit) = mail.test {
        repeat(count) { box.inbox += FakeMessage(it + 1L) }
        account = mail.account(A)
        block()
    }

    private suspend fun open() = db.announcements().open().first().map { it.subject }
    private fun entries() = db.query("SELECT COUNT(*) FROM announcements", null).use { it.moveToFirst(); it.getInt(0) }

    @Test
    fun onlyWhatComesAfterTheFirstFetchIsNew() = test {
        assertEquals(0, entries())
        box.inbox += FakeMessage(4)
        engine.refreshInbox(account)
        engine.refreshInbox(account)
        assertEquals(listOf("Subject 4"), open())
        assertEquals(1, entries())
    }

    @Test
    fun anInboxThatWasEmptyCountsAsFetched() = test(0) {
        box.inbox += FakeMessage(1)
        engine.refreshInbox(account)
        assertEquals(listOf("Subject 1"), open())
    }

    @Test
    fun aBrokenFetchLosesNoneAndDoublesNone() = test {
        repeat(120) { box.inbox += FakeMessage(it + 10L, size = 300_000) } // too large to load the text ahead
        var requests = 0
        box.before = { if (it.startsWith("headers INBOX") && ++requests == 2) throw MailException(MailProblem.NO_CONNECTION) }
        engine.refreshInbox(account)
        assertEquals(50, entries())
        box.failWith(null)
        engine.refreshInbox(account)
        assertEquals(120, entries())
        assertEquals(120, open().size)
    }

    @Test
    fun backFromTheArchiveItIsNotNewAgain() = test {
        box.inbox += FakeMessage(4)
        engine.refreshInbox(account)
        val id = mail.messageId(account, 4)!!
        db.announcements().setDone(listOf(id))
        // Neither move tells where the message is, so the phone has to load it again.
        box.tellsUids = false
        box.before = { if (it.startsWith("find")) throw MailException(MailProblem.SERVER) }
        engine.moves.move(setOf(id), MoveKind.ARCHIVE)
        engine.sendChanges()
        box.failWith(null)
        engine.refreshFolder(mail.folder(account, FolderKind.ARCHIVE).id)
        val archived = db.messages().inFolder(mail.folder(account, FolderKind.ARCHIVE).id).first().single().id
        box.before = { if (it.startsWith("find")) throw MailException(MailProblem.SERVER) }
        engine.moves.move(setOf(archived), MoveKind.INBOX)
        engine.sendChanges()
        engine.refreshInbox(account)
        assertEquals(4, db.messages().sharedInbox().first().size)
        assertEquals(1, entries())
        assertEquals(emptyList<String>(), open())
    }

    @Test
    fun aRebuiltMailboxBringsNothingNewButWhatComesLaterDoes() = test {
        box.uidValidity = 8
        engine.refreshInbox(account)
        assertEquals(0, entries())
        box.inbox += FakeMessage(4)
        engine.refreshInbox(account)
        assertEquals(listOf("Subject 4"), open())
    }

    @Test
    fun theSameMessageTwiceIsAnnouncedOnce() = test {
        box.inbox += FakeMessage(4, messageId = "<same@x>")
        box.inbox += FakeMessage(5, messageId = "<same@x>")
        box.inbox += FakeMessage(6, messageId = null)
        box.inbox += FakeMessage(7, messageId = null)
        engine.refreshInbox(account)
        assertEquals(3, entries())
    }

    @Test
    fun whatIsReadMovedOrDeletedIsNotOpen() = test {
        for (uid in 4L..7) box.inbox += FakeMessage(uid)
        engine.refreshInbox(account)
        engine.setFlag(setOf(mail.messageId(account, 4)!!), MessageFlag.SEEN, true)
        engine.moves.move(setOf(mail.messageId(account, 5)!!), MoveKind.ARCHIVE)
        box.inbox.removeAll { it.uid == 6L }
        engine.refreshInbox(account)
        assertEquals(listOf("Subject 7"), open())
        box.inbox.single { it.uid == 7L }.flags = Flags(seen = true, flagged = false, answered = false)
        engine.refreshInbox(account)
        assertEquals(emptyList<String>(), open())
    }

    @Test
    fun otherFoldersBringNothingNew() = test {
        val archive = mail.folder(account, FolderKind.ARCHIVE).id
        engine.refreshFolder(archive)
        box.folders.getValue("Archive") += FakeMessage(9)
        engine.refreshFolder(archive)
        assertEquals(0, entries())
    }

    @Test
    fun whatIsDoneIsForgottenAfterAWhile() = test {
        box.inbox += FakeMessage(4)
        engine.refreshInbox(account)
        db.announcements().allDone()
        mail.now += 29L * 24 * 60 * 60 * 1000
        engine.tidyUp()
        assertEquals(1, entries())
        mail.now += 2L * 24 * 60 * 60 * 1000
        engine.tidyUp()
        assertEquals(0, entries())
    }

    @Test
    fun aRebuiltMailboxWhoseFirstFetchBreaksIsNotSilentForever() = test(0) {
        for (uid in 501L..503) box.inbox += FakeMessage(uid)
        engine.refreshInbox(account)
        db.announcements().allDone()
        box.uidValidity = 8
        box.inbox.clear()
        for (uid in 1L..3) box.inbox += FakeMessage(uid)
        box.before = { if (it.startsWith("headers INBOX")) throw MailException(MailProblem.NO_CONNECTION) }
        engine.refreshInbox(account)
        box.failWith(null)
        engine.refreshInbox(account)
        assertEquals(emptyList<String>(), open())
        box.inbox += FakeMessage(4)
        engine.refreshInbox(account)
        assertEquals(listOf("Subject 4"), open())
    }
}
