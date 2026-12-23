package eu.clearmail.app.sync

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.MailProblem
import kotlinx.coroutines.flow.first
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

@RunWith(AndroidJUnit4::class)
class DraftsTest {
    private val mail = TestMail()
    private val drafts = mail.drafts

    @After
    fun tearDown() = mail.close()

    private fun onServer(email: String = A) = mail.onServer(email, "Drafts").map { it.text }

    @Test
    fun theServerHasOneVersionTheLast() = mail.test {
        for (tellsUids in listOf(true, false)) {
            mail.servers.of(A).tellsUids = tellsUids
            val a = mail.db.accounts().all().firstOrNull()?.id ?: mail.account(A)
            val id = mail.draft(a, text = "one")
            drafts.opened(id)
            drafts.closed(id, changed = true)
            assertEquals(listOf("one"), onServer())
            drafts.opened(id)
            mail.write(id, text = "two")
            drafts.closed(id, changed = true)
            assertEquals(listOf("two"), onServer())
            assertTrue(mail.onServer(A, "Drafts").single().draft)
            drafts.discard(id)
            assertTrue(onServer().isEmpty())
        }
    }

    @Test
    fun aChangeMadeOfflineIsUploadedWithTheNextFetch() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a, text = "one")
        drafts.closed(id, changed = true)
        mail.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        mail.write(id, text = "two")
        drafts.closed(id, changed = true)
        assertEquals(listOf("one"), onServer())

        mail.servers.of(A).failWith(null)
        mail.engine.refreshInboxes()
        assertEquals(listOf("two"), onServer())
        assertTrue(mail.dao.get(id)!!.uploaded)
    }

    @Test
    fun anOpenDraftIsNotUploaded() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a)
        drafts.opened(id)
        mail.engine.refreshInboxes()
        assertTrue(onServer().isEmpty())
        drafts.closed(id, changed = true)
        assertEquals(1, onServer().size)
    }

    @Test
    fun aDraftDeletedElsewhereGoesUnlessItWasChangedHere() = mail.test {
        val a = mail.account(A)
        val same = mail.draft(a, text = "same")
        val changed = mail.draft(a, text = "old")
        for (id in listOf(same, changed)) drafts.closed(id, changed = true)
        mail.servers.of(A).folders.getValue("Drafts").clear()
        mail.write(changed, text = "new")
        mail.engine.refreshInboxes()
        assertNull(mail.dao.get(same))
        assertNotNull(mail.dao.get(changed))
        assertEquals(listOf("new"), onServer())
    }

    @Test
    fun anUntouchedDraftLeavesNothing() = mail.test {
        val a = mail.account(A)
        val id = mail.maker.new(a)
        drafts.opened(id)
        drafts.closed(id, changed = false)
        assertNull(mail.dao.get(id))
        assertTrue(onServer().isEmpty())
    }

    @Test
    fun discardedAndSentDraftsLeaveTheServerEvenIfItIsAwayNow() = mail.test {
        val a = mail.account(A)
        val discarded = mail.draft(a, text = "one")
        val sent = mail.draft(a, text = "two")
        for (id in listOf(discarded, sent)) drafts.closed(id, changed = true)
        mail.engine.refreshFolder(mail.folder(a, FolderKind.DRAFTS).id)
        assertEquals(2, onServer().size)

        mail.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        drafts.discard(discarded)
        mail.outbox.submit(sent)
        assertNull(mail.dao.get(discarded))
        assertEquals(2, onServer().size)

        mail.servers.of(A).failWith(null)
        mail.engine.refreshInboxes()
        assertTrue(onServer().isEmpty())
        assertTrue(mail.db.messages().inFolder(mail.folder(a, FolderKind.DRAFTS).id).first().isEmpty())
    }

    @Test
    fun aStaleVersionIsNotFetchedAgain() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a)
        drafts.closed(id, changed = true)
        mail.servers.of(A).before = { if (it.startsWith("delete")) throw eu.clearmail.app.mail.MailException(MailProblem.SERVER) }
        drafts.discard(id)
        mail.engine.refreshFolder(mail.folder(a, FolderKind.DRAFTS).id)
        assertEquals(1, onServer().size)
        assertTrue(mail.db.messages().inFolder(mail.folder(a, FolderKind.DRAFTS).id).first().isEmpty())
    }

    @Test
    fun anotherAccountTakesTheDraftToItsOwnServer() = mail.test {
        val a = mail.account(A)
        val b = mail.account(B)
        val id = mail.draft(a)
        drafts.closed(id, changed = true)
        mail.maker.changeSender(id, mail.db.identities().ofAccount(b).single().id)
        assertFalse(mail.dao.get(id)!!.uploaded)
        drafts.closed(id, changed = true)
        mail.engine.refreshInboxes()
        assertTrue(onServer(A).isEmpty())
        assertEquals(1, onServer(B).size)
    }

    @Test
    fun anUploadWithoutAnAnswerLeavesNoSecondVersion() = mail.test {
        val a = mail.account(A)
        fun lose(on: Boolean) { mail.servers.of(A).losesAnswers = on }
        val kept = mail.draft(a, text = "kept")
        lose(true)
        drafts.closed(kept, changed = true)
        lose(false)
        mail.engine.refreshInboxes()
        assertEquals(listOf("kept"), onServer())
        assertNull(mail.dao.get(kept)!!.messageIdHeader)
        drafts.discard(kept)

        val discarded = mail.draft(a)
        val sent = mail.draft(a)
        lose(true)
        for (id in listOf(discarded, sent)) drafts.closed(id, changed = true)
        lose(false)
        drafts.opened(sent)
        drafts.discard(discarded)
        mail.outbox.submit(sent)
        mail.now += 10_000
        mail.outbox.sendDue()
        assertTrue(onServer().isEmpty())
        assertEquals(1, mail.onServer(A, "Sent").size)
    }

    @Test
    fun aDraftInTwoWindowsStaysOpenUntilBothAreClosed() = mail.test {
        val a = mail.account(A)
        val id = mail.draft(a)
        repeat(2) { drafts.opened(id) }
        drafts.closed(id, changed = true)
        assertTrue(onServer().isEmpty())
        drafts.closed(id, changed = true)
        assertEquals(1, onServer().size)
    }
}
