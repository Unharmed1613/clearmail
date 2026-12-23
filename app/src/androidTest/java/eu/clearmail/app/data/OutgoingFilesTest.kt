package eu.clearmail.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import eu.clearmail.app.mail.Account
import eu.clearmail.app.mail.Security
import eu.clearmail.app.mail.ServerConfig
import eu.clearmail.app.sync.FakeCredentials
import eu.clearmail.app.sync.FakeServers
import eu.clearmail.app.sync.SyncEngine
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutgoingFilesTest {
    private val db = testDb()
    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "outgoing-test-${System.nanoTime()}")
    private val files = OutgoingFiles(File(root, "outgoing"))
    private val engine = SyncEngine(db, BodyFiles(File(root, "mail")), files, FakeCredentials(), FakeServers())

    @After
    fun tearDown() {
        db.close()
        root.deleteRecursively()
    }

    private fun write(outgoingId: Long) = files.file(outgoingId, 1).apply { parentFile!!.mkdirs(); writeText("x") }

    @Test
    fun removingAnAccountRemovesWhatWasWrittenThere() = runBlocking {
        val server = ServerConfig("mail.example.org", 993, Security.TLS, "a@example.org")
        val account = engine.addAccount(Account(email = "a@example.org", incoming = server, outgoing = server), "secret", "Anna\nBerg")
        val identity = db.identities().ofAccount(account).single()
        assertEquals("Anna Berg" to "a@example.org", identity.name to identity.address)
        val id = db.outgoing().insert(OutgoingEntity(accountId = account, identityId = identity.id, state = OutgoingState.WAITING, changedAt = 1))
        db.outgoing().insertAttachment(OutgoingAttachmentEntity(outgoingId = id, name = "a", mimeType = "a/b", size = 1))
        db.correspondents().written(account, "x@example.org", null, 1)
        val file = write(id)

        engine.removeAccount(account)

        assertFalse(file.exists())
        for (table in listOf("identities", "outgoing", "outgoing_attachments", "correspondents")) {
            db.query("SELECT COUNT(*) FROM $table", null).use {
                it.moveToFirst()
                assertEquals(table, 0, it.getInt(0))
            }
        }
    }

    @Test
    fun filesWithoutAMessageAreRemovedAtTheStart() = runBlocking {
        val account = db.accounts().insert(accountRow("a@example.org"))
        val id = db.outgoing().insert(OutgoingEntity(accountId = account, changedAt = 1))
        val kept = write(id)
        val stray = write(id + 1)
        engine.removeStrayFiles()
        assertTrue(kept.exists())
        assertFalse(stray.exists())
        assertEquals(listOf(id), files.outgoingIds())
    }
}
