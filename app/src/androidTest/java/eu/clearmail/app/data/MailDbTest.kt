package eu.clearmail.app.data

import android.database.sqlite.SQLiteConstraintException
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.mail.MessageFlag
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MailDbTest {
    private val db = testDb()

    @After
    fun tearDown() = db.close()

    @Test
    fun theSharedInboxMixesTheInboxesOfAllAccounts() = runTest {
        val a = db.accounts().insert(accountRow("a@example.org"))
        val b = db.accounts().insert(accountRow("b@example.org"))
        val inboxA = db.folders().insert(folderRow(a))
        val inboxB = db.folders().insert(folderRow(b))
        val sentA = db.folders().insert(folderRow(a, FolderKind.SENT))
        db.messages().insert(listOf(messageRow(inboxA, 1, 100, "a1"), messageRow(inboxA, 2, 300, "a2"), messageRow(inboxA, 3, 300, "a3")))
        db.messages().insert(listOf(messageRow(inboxB, 9, 200, "b9")))
        db.messages().insert(listOf(messageRow(sentA, 5, 400, "sent")))

        val shared = db.messages().sharedInbox().first()

        assertEquals(listOf("a3", "a2", "b9", "a1"), shared.map { it.subject })
        assertEquals(listOf(a, a, b, a), shared.map { it.accountId })
        assertEquals(listOf("sent"), db.messages().inFolder(sentA).first().map { it.subject })
    }

    @Test
    fun removingAnAccountRemovesEverythingBelowIt() = runTest {
        val a = db.accounts().insert(accountRow("a@example.org"))
        val folder = db.folders().insert(folderRow(a))
        val message = db.messages().insert(listOf(messageRow(folder, 1))).single()
        db.messages().insertAttachments(
            listOf(AttachmentEntity(messageId = message, section = "2", name = "a.pdf", mimeType = "application/pdf", encoding = "base64", size = 1, contentId = null, inline = false)),
        )
        db.pending().put(PendingChange(messageId = message, flag = MessageFlag.SEEN, value = true))

        db.accounts().delete(a)

        for (table in listOf("accounts", "folders", "messages", "attachments", "pending_changes")) {
            db.query("SELECT COUNT(*) FROM $table", null).use {
                it.moveToFirst()
                assertEquals(table, 0, it.getInt(0))
            }
        }
    }

    @Test
    fun theSameChangeTwiceKeepsTheLastValue() = runTest {
        val folder = db.folders().insert(folderRow(db.accounts().insert(accountRow("a@example.org"))))
        val message = db.messages().insert(listOf(messageRow(folder, 1))).single()

        db.pending().put(PendingChange(messageId = message, flag = MessageFlag.SEEN, value = true))
        db.pending().put(PendingChange(messageId = message, flag = MessageFlag.SEEN, value = false))
        db.pending().put(PendingChange(messageId = message, flag = MessageFlag.FLAGGED, value = true))

        assertEquals(
            setOf(MessageFlag.SEEN to false, MessageFlag.FLAGGED to true),
            db.pending().inFolder(folder).map { it.flag to it.value }.toSet(),
        )
    }

    @Test
    fun anAddressExistsOnce() = runTest {
        db.accounts().insert(accountRow("a@example.org"))
        for (same in listOf("a@example.org", "A@Example.org")) {
            assertThrows(SQLiteConstraintException::class.java) {
                kotlinx.coroutines.runBlocking { db.accounts().insert(accountRow(same)) }
            }
        }
    }

    @Test
    fun foldersCountTheirUnreadMessages() = runTest {
        val a = db.accounts().insert(accountRow("a@example.org"))
        val inbox = db.folders().insert(folderRow(a))
        db.folders().insert(folderRow(a, FolderKind.SENT))
        db.messages().insert(listOf(messageRow(inbox, 1), messageRow(inbox, 2), messageRow(inbox, 3, seen = true)))

        assertEquals(mapOf(FolderKind.INBOX to 2, FolderKind.SENT to 0), db.folders().withUnread().first().associate { it.kind to it.unread })
    }
}
