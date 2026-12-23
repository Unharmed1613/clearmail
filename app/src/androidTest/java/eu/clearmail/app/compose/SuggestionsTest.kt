package eu.clearmail.app.compose

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.accountRow
import eu.clearmail.app.data.folderRow
import eu.clearmail.app.data.messageRow
import eu.clearmail.app.data.testDb
import eu.clearmail.app.mail.MailAddress
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SuggestionsTest {
    private val db = testDb()
    private var contacts = emptyList<MailAddress>()

    @After
    fun tearDown() = db.close()

    private suspend fun find(text: String, vararg chosen: String) =
        Suggestions(db.suggestions()) { contacts }.find(text, chosen.toSet()).map { it.address.address }

    private suspend fun sender(folder: Long, uid: Long, address: String, name: String?) =
        db.messages().insert(listOf(messageRow(folder, uid).copy(fromAddress = address, fromName = name)))

    @Test
    fun whomTheUserWritesToComesFirst() = runBlocking {
        val account = db.accounts().insert(accountRow("a@example.org"))
        val inbox = db.folders().insert(folderRow(account))
        db.correspondents().written(account, "anton@example.org", null, 9)
        repeat(2) { db.correspondents().written(account, "anna@example.org", "Anna Berg", 5) }
        contacts = listOf(MailAddress("ANNA@example.org", "Anna"), MailAddress("andi@example.org", "Andi"))
        sender(inbox, 1, "anke@example.org", "Anke")
        sender(inbox, 2, "andi@example.org", "Andi")
        assertEquals(listOf("anna@example.org", "anton@example.org", "andi@example.org", "anke@example.org"), find("an"))
        assertEquals(listOf("anton@example.org", "andi@example.org", "anke@example.org"), find("an", "anna@example.org"))
        contacts = emptyList()
        assertEquals(listOf("anna@example.org"), find("ber"))
        assertEquals(emptyList<String>(), find("a"))
    }

    @Test
    fun unwantedSendersAreLeftOut() = runBlocking {
        val account = db.accounts().insert(accountRow("a@example.org"))
        for ((i, kind) in listOf(FolderKind.SPAM, FolderKind.TRASH, FolderKind.OTHER).withIndex()) {
            sender(db.folders().insert(folderRow(account, kind)), i + 1L, "win$i@example.org", null)
        }
        assertEquals(listOf("win2@example.org"), find("win"))
    }

    @Test
    fun percentAndUnderscoreAreNormalCharacters() = runBlocking {
        val account = db.accounts().insert(accountRow("a@example.org"))
        val inbox = db.folders().insert(folderRow(account))
        sender(inbox, 1, "anna@example.org", "Anna")
        sender(inbox, 2, "an_x@example.org", "Özlem")
        assertEquals(emptyList<String>(), find("an%"))
        assertEquals(listOf("an_x@example.org"), find("an_"))
        assertEquals(listOf("an_x@example.org"), find("öz"))
    }
}
