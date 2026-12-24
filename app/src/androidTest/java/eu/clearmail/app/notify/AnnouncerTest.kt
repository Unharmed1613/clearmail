package eu.clearmail.app.notify

import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.sync.TestMail
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@RunWith(AndroidJUnit4::class)
class AnnouncerTest {
    private val mail = TestMail()
    private val db = mail.db
    private val engine = mail.engine
    private val box = mail.servers.of(A)
    private val board = FakeNoticeBoard()
    private val inFront = MutableStateFlow(false)
    private var announcer = newAnnouncer()
    private var account = 0L

    /** What the next start of the app has. */
    private fun newAnnouncer() = Announcer(db, board, inFront) { mail.now }

    @After
    fun tearDown() {
        engine.scope.cancel()
        mail.close()
    }

    private fun test(block: suspend () -> Unit) = mail.test {
        account = mail.account(A)
        block()
    }

    /** New messages arrive and are fetched. Too large to load their text ahead. */
    private suspend fun arrive(vararg uids: Long, email: String = A, id: Long = account) {
        for (uid in uids) mail.servers.of(email).inbox += FakeMessage(uid, size = 300_000)
        engine.refreshInbox(id)
    }

    @Test
    fun aNewMessageIsAnnouncedOnceWithASound() = test {
        arrive(1)
        announcer.update()
        assertEquals(listOf("Subject 1"), board.subjects())
        assertEquals(listOf(account), board.sounds)
        mail.now += 60_000
        announcer.update()
        announcer = newAnnouncer()
        announcer.update()
        assertEquals(listOf("Subject 1"), board.subjects())
        assertEquals(1, board.sounds.size)
        assertEquals(A, board.known[account])
    }

    @Test
    fun blocksOfALargeFetchShareASound() = test {
        for (uid in 1L..3L) {
            arrive(uid)
            announcer.update()
            mail.now += 2_000
        }
        assertEquals(3, board.subjects().size)
        assertEquals(1, board.sounds.size)
        mail.now += 10_000
        arrive(4)
        announcer.update()
        assertEquals(2, board.sounds.size)
    }

    @Test
    fun aFewOfManyAreShownTheNewestFirst() = test {
        arrive(*(1L..60L).toList().toLongArray())
        announcer.update()
        assertEquals((60L downTo 53L).map { "Subject $it" }, board.subjects())
        assertEquals(60, board.totals[account])
    }

    @Test
    fun manyAccountsShareTheRoom() = test {
        val accounts = (1..6).map { "x$it@example.org" }.associateWith { mail.account(it) }
        for ((email, id) in accounts) arrive(*(1L..10L).toList().toLongArray(), email = email, id = id)
        announcer.update()
        assertEquals(40, board.subjects().size)
        assertTrue(board.mails.values.all { it.size <= 8 })
    }

    @Test
    fun whatIsReadElsewhereGoes() = test {
        arrive(1, 2)
        announcer.update()
        box.inbox.first { it.uid == 1L }.let { it.flags = it.flags.copy(seen = true) }
        engine.refreshInbox(account)
        announcer.update()
        assertEquals(listOf("Subject 2"), board.subjects())
    }

    @Test
    fun whileTheAppIsOpenNothingIsAnnouncedNorLater() = test {
        arrive(1)
        announcer.update()
        inFront.value = true
        arrive(2)
        announcer.update()
        assertEquals(emptyList<String>(), board.subjects())
        inFront.value = false
        announcer.update()
        assertEquals(emptyList<String>(), board.subjects())
        assertEquals(1, board.sounds.size)
    }

    @Test
    fun whatWasNotAllowedDoesNotFloodLater() = test {
        board.allowed = false
        arrive(1, 2, 3, 4, 5)
        announcer.update()
        board.allowed = true
        announcer.update()
        assertEquals(emptyList<String>(), board.subjects())
        arrive(6)
        announcer.update()
        assertEquals(listOf("Subject 6"), board.subjects())
        assertEquals(1, board.sounds.size)
    }

    @Test
    fun aRejectedPasswordIsToldOnceAndTakenBack() = test {
        box.failWith(MailProblem.SIGN_IN)
        suspend fun fetch() {
            engine.refreshInbox(account)
            announcer.update()
        }
        fetch()
        assertEquals(0, board.problemsShown.size)
        fetch()
        assertEquals(MailProblem.SIGN_IN, board.problems[account])
        fetch()
        inFront.value = true
        fetch()
        assertEquals(1, board.problemsShown.size)
        assertEquals(1, board.problems.size)
        box.failWith(null)
        fetch()
        assertEquals(0, board.problems.size)
    }

    @Test
    fun buttonsNeedTheirFolder() = test {
        arrive(1)
        mail.servers.of("b@example.org").createsFolders = false
        val b = mail.account("b@example.org")
        arrive(1, email = "b@example.org", id = b)
        announcer.update()
        assertTrue(board.mails[account]!!.single().run { canArchive && canDelete })
        assertFalse(board.mails[b]!!.single().run { canArchive || canDelete })
    }
}
