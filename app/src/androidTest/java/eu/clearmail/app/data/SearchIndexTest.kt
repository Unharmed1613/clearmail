package eu.clearmail.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.sync.FakeCredentials
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.sync.FakeServers
import eu.clearmail.app.sync.MoveKind
import eu.clearmail.app.sync.SyncEngine
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@RunWith(AndroidJUnit4::class)
class SearchIndexTest {
    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "search-${System.nanoTime()}")
    private val db = testDb()
    private val files = BodyFiles(File(root, "mail"))
    private val servers = FakeServers()
    private val engine = SyncEngine(db, files, OutgoingFiles(File(root, "outgoing")), FakeCredentials(), servers)

    @After
    fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private suspend fun account(vararg messages: FakeMessage): Long {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, A)
        val id = engine.addAccount(Account(email = A, incoming = server, outgoing = server), "secret")
        servers.of(A).inbox += messages
        engine.refreshInboxes()
        return id
    }

    private suspend fun find(text: String) = db.search().search(ftsQuery(text)!!, 200).first()
    private suspend fun subjects(text: String) = find(text).map { it.message.subject }

    @Test
    fun lettersAreFoundWithAndWithoutTheirMarks() = runBlocking {
        account(FakeMessage(1, "Müller"), FakeMessage(2, "MULLER"), FakeMessage(3, "Miller"))
        assertEquals(listOf("MULLER", "Müller"), subjects("mull"))
        assertEquals(listOf("MULLER", "Müller"), subjects("müller"))
    }

    @Test
    fun peopleAreFoundInAnyOrder() = runBlocking {
        account(FakeMessage(1, "One", fromName = "Anna Berg"), FakeMessage(2, "Two", fromName = "Ben", fromAddress = "ben@example.org", to = "Eva <eva@test.example>"))
        assertEquals(listOf("One"), subjects("berg anna"))
        assertEquals(listOf("Two"), subjects("eva@test"))
        assertEquals(emptyList<String>(), subjects("anna eva"))
    }

    @Test
    fun aWordInTheLoadedTextIsFound() = runBlocking {
        account(FakeMessage(1, "One", text = "The harbour at night"), FakeMessage(2, "Two", html = "<p>All about <b>light</b>houses</p>", text = null))
        assertEquals(listOf("One"), subjects("harbour"))
        assertEquals(listOf("Two"), subjects("lighthouses"))
        assertEquals(listOf("One"), subjects("one night")) // words from different parts
    }

    @Test
    fun wordsAreFoundInHindiAndChinese() = runBlocking {
        account(
            FakeMessage(1, "चाबी किसके पास है?"), FakeMessage(2, "बढ़िया, तो मैं चलती हूं"),
            FakeMessage(3, "晚上体育馆的钥匙在谁那里"), FakeMessage(4, "匙和钥", text = "我们的钥匙", fromName = "周浩然"),
        )
        assertEquals(listOf("चाबी किसके पास है?"), subjects("चाबी"))
        assertEquals(listOf("匙和钥", "晚上体育馆的钥匙在谁那里"), subjects("钥匙"))
        assertEquals(listOf("匙和钥"), subjects("浩然"))
        assertEquals(listOf("晚上体育馆的钥匙在谁那里"), subjects("体育馆"))
    }

    @Test
    fun messagesFromBeforeThereWasASearchAreAdded() = runBlocking {
        account(FakeMessage(1, "Harbour"), FakeMessage(2, "Two", text = "lighthouse"))
        db.search().delete(db.messages().allIds())
        assertEquals(0, find("harbour").size)
        engine.tidyUp()
        assertEquals(listOf("Harbour"), subjects("harbour"))
        assertEquals(listOf("Two"), subjects("lighthouse"))
    }

    @Test
    fun whatIsGoneIsNotInTheIndexEither() = runBlocking {
        val id = account(FakeMessage(1, "Harbour"), FakeMessage(2, "Harbour again"))
        servers.of(A).inbox.removeAll { it.uid == 1L }
        engine.refreshInboxes()
        assertEquals(1, db.search().count())
        db.search().put(listOf(MessageText(9_999, "stray", "", "")))
        engine.tidyUp()
        assertEquals(1, db.search().count())
        engine.removeAccount(id)
        assertEquals(0, db.search().count())
    }

    @Test
    fun hitsNameTheFolderTheyAreShownIn() = runBlocking {
        val account = account(FakeMessage(1, "Harbour"), FakeMessage(2, "Harbour again"))
        engine.moves.move(setOf(find("again").single().message.id), MoveKind.TRASH)
        assertEquals(listOf(FolderKind.TRASH, FolderKind.INBOX), find("harbour").map { it.folderKind })
        val drafts = db.folders().ofAccount(account).first { it.kind == FolderKind.DRAFTS }.id
        db.messages().insert(listOf(messageRow(drafts, 1, subject = "Harbour draft")))
        engine.tidyUp()
        assertEquals(2, find("harbour").size) // drafts are found where they are written
    }

    @Test
    fun tenThousandMessagesAreSearchedAtOnce() = runBlocking {
        val folder = db.folders().insert(folderRow(db.accounts().insert(accountRow(A))))
        val ids = db.messages().insert((1L..10_000L).map { messageRow(folder, it) })
        ids.chunked(1_000).forEach { block -> db.search().put(block.map { MessageText(it, "Subject $it", "Anna Berg anna@example.org", "Some words of the text number $it") }) }
        find("subject")
        for (text in listOf("subject", "anna", "number 77")) {
            val start = System.nanoTime()
            assertTrue(find(text).isNotEmpty())
            val millis = (System.nanoTime() - start) / 1_000_000
            assertTrue("$text: $millis ms", millis < 200)
        }
    }
}
