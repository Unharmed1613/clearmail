package eu.clearmail.app.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class OutgoingDaoTest {
    private val db = testDb()
    private val dao = db.outgoing()

    @After
    fun tearDown() = db.close()

    private suspend fun account() = db.accounts().insert(accountRow("a@example.org"))
    private suspend fun row(state: OutgoingState, account: Long, sendAt: Long? = null) =
        dao.insert(OutgoingEntity(accountId = account, state = state, sendAt = sendAt, changedAt = 1, messageIdHeader = "<x@example.org>"))

    @Test
    fun aMessageIsClaimedOnce() = runBlocking {
        val account = account()
        repeat(20) {
            val id = row(OutgoingState.WAITING, account)
            val claims = coroutineScope { List(4) { async(Dispatchers.IO) { dao.claim(id, 5) } }.awaitAll() }
            assertEquals(1, claims.sum())
        }
    }

    @Test
    fun nothingIsClaimedBeforeItsTime() = runBlocking {
        val id = row(OutgoingState.WAITING, account(), sendAt = 100)
        assertEquals(0, dao.claim(id, 99))
        assertEquals(emptyList<Long>(), dao.due(99))
        assertEquals(listOf(id), dao.due(100))
        assertEquals(1, dao.claim(id, 100))
    }

    @Test
    fun onlyWhatHasNotLeftCanBeTakenBack() = runBlocking {
        val account = account()
        val taken = OutgoingState.entries.filter { dao.takeBack(row(it, account)) == 1 }
        assertEquals(listOf(OutgoingState.WAITING, OutgoingState.FAILED), taken)
        assertEquals(3, dao.drafts(account).first().size)
    }

    @Test
    fun aMessageOnItsWayIsNotOverwritten() = runBlocking {
        val id = row(OutgoingState.WAITING, account())
        assertEquals(0, dao.write(id, "x@example.org", "", "", "s", "t", 2))
        assertEquals("", dao.get(id)!!.text)
    }

    @Test
    fun whatWasWrittenDuringTheUploadIsUploadedAgain() = runBlocking {
        val account = account()
        val folder = db.folders().insert(folderRow(account, FolderKind.DRAFTS))
        val id = row(OutgoingState.DRAFT, account)
        dao.write(id, "", "", "", "", "new", 2)
        dao.setUploaded(id, folder, 5, 7, changedAt = 1)
        assertFalse(dao.get(id)!!.uploaded)

        dao.makeStale(id)
        assertEquals(listOf(5L), dao.staleUids(folder))
        assertNull(dao.get(id)!!.draftUid)
    }

    @Test
    fun aLostFolderKeepsTheDraft() = runBlocking {
        val account = account()
        val folder = db.folders().insert(folderRow(account, FolderKind.DRAFTS))
        val id = row(OutgoingState.DRAFT, account)
        dao.setUploaded(id, folder, 5, 7, changedAt = 1)
        db.folders().delete(folder)
        assertNotNull(dao.get(id))
        assertNull(dao.get(id)!!.draftFolderId)
    }

    @Test
    fun theLongestTextCanBeRead() = runBlocking {
        val id = row(OutgoingState.DRAFT, account())
        dao.write(id, "", "", "", "", "語".repeat(TEXT_LENGTH), 2)
        assertEquals(TEXT_LENGTH, dao.get(id)!!.text.length)
    }

    @Test
    fun correspondentsAreCounted() = runBlocking {
        val account = account()
        db.correspondents().written(account, "anna@example.org", "Anna", 5)
        db.correspondents().written(account, "Anna@example.org", null, 3)
        val anna = db.correspondents().get(account, "ANNA@example.org")!!
        assertEquals(listOf("anna@example.org", "Anna", 2, 5L), listOf(anna.address, anna.name, anna.count, anna.lastAt))
    }

    @Test
    fun theTimeToUndoSurvivesARestart() = runBlocking {
        val file = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "undo-${System.nanoTime()}.preferences_pb")
        suspend fun <T> settings(block: suspend (Settings) -> T): T {
            val job = Job()
            return try {
                block(Settings(PreferenceDataStoreFactory.create(scope = CoroutineScope(job + Dispatchers.IO)) { file }))
            } finally {
                job.cancelAndJoin()
            }
        }
        assertEquals(10, settings { it.undoSeconds.first() })
        settings { it.setUndoSeconds(30) }
        assertEquals(30, settings { it.undoSeconds.first() })
        file.delete()
        Unit
    }
}
