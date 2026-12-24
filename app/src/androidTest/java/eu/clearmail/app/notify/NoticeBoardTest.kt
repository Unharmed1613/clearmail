package eu.clearmail.app.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.content.pm.PackageManager
import android.os.Build
import android.service.notification.StatusBarNotification
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.R
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.ui.TestApp
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

private const val A = 900_001L
private const val B = 900_002L

/** Android refuses notifications about something older than two weeks. */
private val NOW = System.currentTimeMillis()

/** With the real notifications of the test version of clearmail. */
@RunWith(AndroidJUnit4::class)
class NoticeBoardTest {
    private val app = TestApp().apply { use() } // so that the real data shows nothing meanwhile
    private val context = app.context
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val board = AndroidNoticeBoard(context)
    private val allowed = Build.VERSION.SDK_INT < 33 ||
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    @Before
    fun setUp() = board.setAccounts(mapOf(A to "a@example.org", B to "b@example.org"))

    @After
    fun tearDown() {
        board.setAccounts(emptyMap())
        manager.cancel("test", 1)
        app.close()
    }

    private fun notice(id: Long, sender: String? = "Anna", subject: String? = "Hi $id", preview: String? = "Text", delete: Boolean = true) =
        MailNotice(id, sender, subject, preview, NOW + id, canArchive = true, canDelete = delete)

    private fun active(): Map<String, StatusBarNotification> = manager.activeNotifications.filter { it.tag != null }.associateBy { it.tag }

    /** Android shows and removes a moment later. */
    private fun await(vararg tags: String): Map<String, StatusBarNotification> {
        val until = System.currentTimeMillis() + 10_000
        while (active().keys != tags.toSet() && System.currentTimeMillis() < until) Thread.sleep(50)
        return active().also { assertEquals(tags.toSet(), it.keys) }
    }

    private fun Notification.text(key: String) = extras.getCharSequence(key)?.toString()
    private fun show(vararg mails: MailNotice, alert: Boolean = false) = board.showMails(A, "a@example.org", mails.toList(), mails.size, alert)

    @Test
    fun aMessageShowsWhoAndWhatButNotOnTheLockScreen() {
        assumeTrue(allowed)
        show(notice(1), alert = true)
        val shown = await("mail:1", "account:$A")
        val note = shown.getValue("mail:1").notification
        assertEquals("Anna", note.text(Notification.EXTRA_TITLE))
        assertEquals("Hi 1", note.text(Notification.EXTRA_TEXT))
        assertEquals(Notification.VISIBILITY_PRIVATE, note.visibility)
        assertEquals(listOf(R.string.archive, R.string.delete, R.string.mark_read_short).map(context::getString), note.actions.map { it.title })
        val one = context.resources.getQuantityString(R.plurals.new_mails, 1, 1)
        for (each in shown.values) {
            val public = each.notification.publicVersion
            assertEquals(one, public.text(Notification.EXTRA_TEXT))
            assertNull(public.actions)
            assertFalse(public.extras.toString().contains("Anna") || public.extras.toString().contains("a@example.org"))
        }
    }

    @Test
    fun withoutATrashThereIsNoDelete() {
        assumeTrue(allowed)
        show(notice(1, delete = false))
        assertEquals(2, await("mail:1", "account:$A").getValue("mail:1").notification.actions.size)
    }

    @Test
    fun whatOthersWriteBecomesOneShortLine() {
        assumeTrue(allowed)
        show(notice(1, sender = "Your bank\r\n\u202Eknab\u0000 " + "x".repeat(10_000), subject = " \n ", preview = null))
        val note = await("mail:1", "account:$A").getValue("mail:1").notification
        val title = note.text(Notification.EXTRA_TITLE)!!
        assertTrue(title.startsWith("Your bank knab x"))
        assertEquals(200, title.length)
        assertEquals(context.getString(R.string.no_subject), note.text(Notification.EXTRA_TEXT))
    }

    @Test
    fun onlyWhatIsStillNewStays() {
        assumeTrue(allowed)
        show(notice(1), notice(2))
        await("mail:1", "mail:2", "account:$A")
        show(notice(2))
        await("mail:2", "account:$A")
        show()
        await()
    }

    @Test
    fun whatTheUserSwipedAwayStaysAway() {
        assumeTrue(allowed)
        show(notice(1), notice(2))
        await("mail:1", "mail:2", "account:$A")
        manager.cancel("mail:1", 1)
        await("mail:2", "account:$A")
        show(notice(1), notice(2))
        Thread.sleep(500)
        await("mail:2", "account:$A")
    }

    @Test
    fun anAccountTakesItsNotificationsAndItsKindWithIt() {
        assertEquals("a@example.org", manager.getNotificationChannel(mailChannel(A)).name)
        if (allowed) {
            show(notice(1))
            board.showProblem(A, "a@example.org", MailProblem.SIGN_IN)
            board.showMails(B, "b@example.org", listOf(notice(3)), 1, false)
            await("mail:1", "account:$A", "problem:$A", "mail:3", "account:$B")
        }
        board.setAccounts(mapOf(B to "b@example.org"))
        assertNull(manager.getNotificationChannel(mailChannel(A)))
        assertNotNull(manager.getNotificationChannel(mailChannel(B)))
        if (allowed) await("mail:3", "account:$B")
    }

    @Test
    fun aSolvedProblemGoes() {
        assumeTrue(allowed)
        board.showProblem(A, "a@example.org", MailProblem.SIGN_IN)
        assertTrue(await("problem:$A").values.single().notification.text(Notification.EXTRA_TITLE)!!.contains("a@example.org"))
        board.removeProblem(A)
        await()
    }

    /** Runs as well without the permission, where nothing may crash. */
    @Test
    fun theTestSaysWhetherAndroidShowsIt() {
        assertEquals(allowed, board.status().allowed)
        show(notice(1), alert = true)
        board.showProblem(A, "a@example.org", MailProblem.SERVER)
        board.removeProblem(A)
        show()
        assertEquals(allowed, board.showTest())
        if (allowed) await("test") else assertEquals(emptySet<String>(), active().keys)
    }
}
