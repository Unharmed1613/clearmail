package eu.clearmail.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConversationLinksTest {
    private val db = testDb()
    private val links = ConversationLinks(db)
    private var account = 0L
    private var inbox = 0L
    private var uid = 0L

    @Before
    fun setUp() = runBlocking {
        account = db.accounts().insert(accountRow("a@example.org"))
        inbox = db.folders().insert(folderRow(account))
    }

    @After fun tearDown() = db.close()

    private suspend fun store(id: String?, references: String? = null, folder: Long = inbox): Long {
        val message = db.messages().insert(listOf(messageRow(folder, ++uid, messageId = id, references = references, subject = "Same"))).single()
        links.link(listOf(message))
        return message
    }

    private suspend fun conversation(message: Long) = db.messages().get(message)!!.conversationId.also { assertNotNull(it) }

    @Test
    fun aReplyMayComeBeforeTheFirstMessage() = runBlocking {
        val reply = store("<b@x>", "<a@x>")
        assertEquals(conversation(reply), conversation(store("<a@x>")))
    }

    @Test
    fun aMessageInBetweenJoinsTwoConversations() = runBlocking {
        val a = store("<a@x>")
        val c = store("<c@x>", "<b@x>")
        val first = conversation(a)
        assertNotEquals(first, conversation(c))

        val b = store("<b@x>", "<a@x>")

        assertEquals(listOf(first, first, first), listOf(a, b, c).map { conversation(it) })
        assertEquals(first, conversation(store("<d@x>", "<c@x>")))
    }

    @Test
    fun aMessageThatIsNotOnThePhoneStillConnects() = runBlocking {
        assertEquals(conversation(store("<b@x>", "<gone@x>")), conversation(store("<c@x>", "<gone@x>")))
    }

    @Test
    fun theSameSubjectIsNotEnough() = runBlocking {
        assertNotEquals(conversation(store("<a@x>")), conversation(store("<b@x>")))
        assertNotEquals(conversation(store(null)), conversation(store(null)))
    }

    @Test
    fun copiesInTwoFoldersBelongTogether() = runBlocking {
        val archive = db.folders().insert(folderRow(account, FolderKind.ARCHIVE))
        assertEquals(conversation(store("<a@x>")), conversation(store("<a@x>", folder = archive)))
    }

    @Test
    fun accountsStayApart() = runBlocking {
        val other = db.folders().insert(folderRow(db.accounts().insert(accountRow("b@example.org"))))
        assertNotEquals(conversation(store("<a@x>")), conversation(store("<a@x>", folder = other)))
    }

    @Test
    fun conversationsWithoutMessagesAreRemoved() = runBlocking {
        val gone = store("<a@x>")
        val stays = store("<b@x>")
        db.messages().delete(gone)
        links.removeEmpty()
        assertEquals(emptyList<Long>(), db.conversations().conversationsWith(account, listOf("a@x")))
        assertEquals(listOf(conversation(stays)), db.conversations().conversationsWith(account, listOf("b@x")))
    }

    @Test
    fun aMoveIsForgottenWithItsTarget() = runBlocking {
        val archive = db.folders().insert(folderRow(account, FolderKind.ARCHIVE))
        val message = store("<a@x>")
        db.moves().put(listOf(PendingMove(messageId = message, targetFolderId = archive)))
        assertEquals(archive, db.moves().of(message)!!.targetFolderId)
        db.folders().delete(archive)
        assertNull(db.moves().of(message))
        assertNotNull(db.messages().get(message))
    }
}
