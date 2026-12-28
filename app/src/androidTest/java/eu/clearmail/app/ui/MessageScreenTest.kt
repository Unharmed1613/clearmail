package eu.clearmail.app.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.os.SystemClock
import android.provider.OpenableColumns
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.MainActivity
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.ImageSender
import eu.clearmail.app.mail.AttachmentInfo
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.sync.FakeMessage
import eu.clearmail.app.ui.message.attachmentUri
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

/** Counts who knocks. A connection is counted before TLS starts, so no certificate is needed. */
private class Knocks : AutoCloseable {
    private val socket = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
    val count = AtomicInteger()
    val url = "https://127.0.0.1:${socket.localPort}"

    init {
        thread(isDaemon = true) {
            try {
                while (true) socket.accept().use { count.incrementAndGet() }
            } catch (_: java.io.IOException) {
            }
        }
    }

    override fun close() = socket.close()
}

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class MessageScreenTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private val knocks = Knocks()

    @After
    fun tearDown() {
        app.close()
        knocks.close()
    }

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 15_000)

    /** The message is on the phone before the app opens, as after a fetch. */
    private fun launchWith(message: FakeMessage): ActivityScenario<MainActivity> {
        app.addAccount(A)
        app.servers.of(A).inbox += message
        runBlocking { app.engine.refreshInboxes() }
        return app.launch()
    }

    private fun open(subject: String = "Subject 1") {
        await(subject)
        compose.onNodeWithText(subject).performClick()
        compose.waitUntilAtLeastOneExists(androidx.compose.ui.test.hasContentDescription(app.text(R.string.back)), 10_000)
    }

    private fun webView(scenario: ActivityScenario<MainActivity>): WebView? {
        var found: WebView? = null
        scenario.onActivity { found = find(it.window.decorView) }
        return found
    }

    private fun find(view: View): WebView? = view as? WebView
        ?: (view as? ViewGroup)?.let { group -> (0 until group.childCount).firstNotNullOfOrNull { find(group.getChildAt(it)) } }

    /** Waits until the message can be read. [whole]: until nothing more is added below. */
    private fun awaitShown(scenario: ActivityScenario<MainActivity>, whole: Boolean = true): WebView {
        compose.waitUntil(45_000) { // a cold WebView takes long on a busy device
            var shown = false
            val view = webView(scenario)
            scenario.onActivity { shown = view != null && (!whole || view.progress == 100) && view.contentHeight > 0 && view.height > 0 }
            shown
        }
        SystemClock.sleep(500)
        return webView(scenario)!!
    }

    private fun picture(scenario: ActivityScenario<MainActivity>, view: WebView): Bitmap {
        lateinit var bitmap: Bitmap
        scenario.onActivity {
            bitmap = Bitmap.createBitmap(view.width, minOf(view.height, 2_000), Bitmap.Config.ARGB_8888)
            view.draw(Canvas(bitmap))
        }
        return bitmap
    }

    private fun hasRed(bitmap: Bitmap): Boolean = (0 until bitmap.height step 5).any { y ->
        (0 until bitmap.width step 5).any { x ->
            val c = bitmap.getPixel(x, y)
            Color.red(c) > 150 && Color.green(c) < 100 && Color.blue(c) < 100
        }
    }

    private fun remoteMail(uid: Long = 1, fromName: String? = "Anna Berg", fromAddress: String? = "anna@example.org") = FakeMessage(
        uid, fromName = fromName, fromAddress = fromAddress, text = "x", html = """<html><head><link rel="prefetch" href="${knocks.url}/prefetch"><link rel="preconnect" href="${knocks.url}">
            <link rel="stylesheet" href="${knocks.url}/a.css"><style>@import url(${knocks.url}/b.css); p{background:url(${knocks.url}/c.png)}</style></head>
            <body background="${knocks.url}/d.png"><p>Hello</p><img src="${knocks.url}/e.png" srcset="${knocks.url}/f.png 2x" width="20" height="20">
            <video src="${knocks.url}/g.mp4" poster="${knocks.url}/h.png"></video><div style="background-image:url('${knocks.url}/i.png')">Text</div></body></html>""",
    )

    @Test
    fun openingLoadsNothingUntilAsked() {
        val scenario = launchWith(remoteMail())
        open()
        awaitShown(scenario)
        await(app.text(R.string.images_hidden))
        SystemClock.sleep(1_500)
        assertEquals(0, knocks.count.get())

        compose.onNodeWithText(app.text(R.string.load_images)).performClick()
        compose.waitUntil(15_000) { knocks.count.get() > 0 } // proves that the count above would have seen a request
        compose.onAllNodesWithText(app.text(R.string.images_hidden)).assertCountEquals(0)

        scenario.recreate()
        awaitShown(scenario)
        compose.onAllNodesWithText(app.text(R.string.images_hidden)).assertCountEquals(0)

        compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        open()
        await(app.text(R.string.images_hidden))
    }

    private fun opensWithImages(scenario: ActivityScenario<MainActivity>, subject: String) {
        knocks.count.set(0)
        open(subject)
        compose.waitUntil(45_000) { knocks.count.get() > 0 }
        awaitShown(scenario)
        compose.onAllNodesWithText(app.text(R.string.images_hidden)).assertCountEquals(0)
        backToTheList()
    }

    private fun opensWithoutImages(scenario: ActivityScenario<MainActivity>, subject: String, canAllow: Boolean) {
        knocks.count.set(0)
        open(subject)
        awaitShown(scenario)
        await(app.text(R.string.images_hidden))
        compose.onNodeWithText(app.text(R.string.load_images)).assertIsDisplayed()
        compose.onAllNodesWithText(app.text(R.string.load_images_always)).assertCountEquals(if (canAllow) 1 else 0)
        SystemClock.sleep(1_000)
        assertEquals(0, knocks.count.get())
    }

    @Test
    fun imagesOfAChosenSenderAppearAlways() {
        app.addAccount(A)
        app.servers.of(A).inbox += listOf(
            remoteMail(1), remoteMail(2, fromAddress = "Anna@Example.org"), remoteMail(3, fromAddress = "anna@example.com"), remoteMail(4, fromAddress = null),
        )
        runBlocking { app.engine.refreshInboxes() }
        val scenario = app.launch()
        opensWithoutImages(scenario, "Subject 1", canAllow = true)
        compose.onNodeWithText(app.text(R.string.load_images_always)).performClick()
        compose.waitUntil(15_000) { knocks.count.get() > 0 }
        backToTheList()
        opensWithImages(scenario, "Subject 2")
        opensWithoutImages(scenario, "Subject 3", canAllow = true) // the same name, but somebody else
        backToTheList()
        opensWithoutImages(scenario, "Subject 4", canAllow = false)
    }

    @Test
    fun inSpamImagesStayHiddenAlsoOfAChosenSender() {
        app.addAccount(A)
        app.servers.of(A).kinds["Spam"] = FolderKind.SPAM
        app.servers.of(A).folders["Spam"] = mutableListOf(remoteMail())
        runBlocking {
            app.engine.refreshInboxes()
            app.engine.refreshFolder(app.db.folders().ofAccount(1).single { it.kind == FolderKind.SPAM }.id)
            app.db.imageSenders().allow(ImageSender("anna@example.org"))
        }
        val scenario = app.launch()
        compose.waitUntilAtLeastOneExists(androidx.compose.ui.test.hasTestTag("menu"), 15_000)
        compose.onNodeWithTag("menu").performClick()
        compose.onNodeWithText(app.text(R.string.folder_spam)).performClick()
        opensWithoutImages(scenario, "Subject 1", canAllow = false)
        compose.onNodeWithText(app.text(R.string.load_images)).performClick()
        compose.waitUntil(15_000) { knocks.count.get() > 0 }
    }

    @Test
    fun embeddedImagesAppearOffline() {
        val image = AttachmentInfo("2", "logo.png", "image/png", "base64", 100, "logo@example.org", true)
        val html = """<img src="cid:logo@example.org" style="width:300px;height:200px"><p>Logo</p>"""
        app.addAccount(A)
        app.servers.of(A).inbox += FakeMessage(1, html = html, attachments = listOf(image))
        runBlocking {
            app.engine.refreshInboxes()
            val id = app.db.messages().sharedInbox().first().single().id
            val png = ByteArrayOutputStream()
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.RED) }.compress(Bitmap.CompressFormat.PNG, 100, png)
            app.files.attachment(id, app.db.messages().attachments(id).single().id).writeBytes(png.toByteArray())
        }
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        app.online.value = false
        val scenario = app.launch()
        open()
        val view = awaitShown(scenario)
        compose.waitUntil(10_000) { hasRed(picture(scenario, view)) }
        compose.onAllNodesWithText("logo.png").assertCountEquals(0)
    }

    @Test
    fun aWideMailFitsTheScreen() {
        val html = "<table width=1500 style='background:#fff'><tr><td>Left</td><td align=right>Right</td></tr></table>"
        val view = awaitShown(launchWith(FakeMessage(1, html = html)).also { open() })
        compose.runOnIdle {
            assertFalse("runs out of the screen", view.canScrollHorizontally(1))
            assertTrue("no height", view.height > 0)
        }
    }

    @Test
    fun openingMarksAsReadHereAndOnTheServer() {
        launchWith(FakeMessage(1))
        app.servers.of(A).before = { if (it.startsWith("setFlag")) throw eu.clearmail.app.mail.MailException(MailProblem.NO_CONNECTION) }
        open()
        compose.waitUntil(5_000) { runBlocking { app.db.messages().sharedInbox().first().single().seen } }
        assertEquals(MessageFlag.SEEN, runBlocking { app.db.pending().ofAccount(1) }.single().flag)
        app.servers.of(A).failWith(null)
        runBlocking { app.engine.sendChanges() }
        assertTrue(app.servers.of(A).inbox.single().flags.seen)
    }

    @Test
    fun markingAsUnreadGoesBackToTheList() {
        launchWith(FakeMessage(1))
        open()
        compose.waitUntil(5_000) { app.servers.of(A).inbox.single().flags.seen }
        compose.onNodeWithContentDescription(app.text(R.string.more)).performClick()
        compose.onNodeWithText(app.text(R.string.mark_unread)).performClick()
        await(app.text(R.string.inbox))
        compose.waitUntil(5_000) { !app.servers.of(A).inbox.single().flags.seen }
    }

    @Test
    fun aLinkShowsItsTargetAndOpensOnlyWhenAsked() {
        val link = """<a style="display:block;height:900px;background:#ddd" href="https://evil.example/login?utm_source=x&amp;id=1">www.bank.example</a>"""
        val scenario = launchWith(FakeMessage(1, html = link))
        open()
        val view = awaitShown(scenario)
        tap(scenario, view)
        await(app.text(R.string.warning_other_host))
        compose.onNodeWithText("evil.example").assertIsDisplayed()
        compose.onNodeWithText("https://evil.example/login?id=1").assertIsDisplayed()
        await(app.context.resources.getQuantityString(R.plurals.tracking_removed, 1, 1))
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
        compose.onNodeWithText(app.text(R.string.cancel)).performClick()
        compose.onAllNodesWithText("evil.example").assertCountEquals(0)
        assertEquals(Lifecycle.State.RESUMED, scenario.state)
    }

    /** Straight into the view, so that no other app on a shared device can receive it. */
    private fun tap(scenario: ActivityScenario<MainActivity>, view: WebView) = scenario.onActivity {
        val at = SystemClock.uptimeMillis()
        for ((action, time) in listOf(MotionEvent.ACTION_DOWN to at, MotionEvent.ACTION_UP to at + 60)) {
            val event = MotionEvent.obtain(at, time, action, view.width / 2f, 200f, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
    }

    @Test
    fun aVeryLargeMessageOpensAndSurvivesTurning() {
        val html = "<p>Some words that fill the page.</p>".repeat(5 * 1024 * 1024 / 36) + "<img src=\"${knocks.url}/a.png\">"
        val scenario = launchWith(FakeMessage(1, html = html, size = 5 * 1024 * 1024))
        open()
        await(app.text(R.string.only_as_text))
        compose.onNodeWithText(app.text(R.string.show_original_message)).performClick()
        awaitShown(scenario, whole = false)
        await(app.text(R.string.images_hidden))
        scenario.recreate()
        awaitShown(scenario, whole = false)
        compose.onNodeWithText("Subject 1").assertIsDisplayed()
        assertEquals(0, knocks.count.get())
    }

    private fun backToTheList() {
        compose.onNodeWithContentDescription(app.text(R.string.back)).performClick()
        await(app.text(R.string.inbox))
    }

    @Test
    fun aHugeMessageIsShownAsTextUntilTheOriginalIsWanted() {
        val scenario = launchWith(FakeMessage(1, text = null, html = "<p>Some words that fill the page.</p>".repeat(1_500_000 / 36)))
        repeat(2) {
            open()
            await(app.text(R.string.only_as_text))
            compose.waitUntilAtLeastOneExists(hasText("Some words that fill the page.\n\nSome", substring = true), 15_000)
            assertEquals(null, webView(scenario))
            backToTheList()
        }
        open()
        await(app.text(R.string.show_original_message))
        compose.onNodeWithText(app.text(R.string.show_original_message)).performClick()
        awaitShown(scenario, whole = false)
        compose.onAllNodesWithText(app.text(R.string.only_as_text)).assertCountEquals(0)
    }

    @Test
    fun deeplyNestedHtmlDoesNotEndTheApp() {
        val scenario = launchWith(FakeMessage(1, text = null, html = "<div>".repeat(50_000) + "Deep words" + "</div>".repeat(50_000)))
        repeat(2) {
            open()
            compose.waitUntil(45_000) {
                var shown = false
                val view = webView(scenario)
                scenario.onActivity { shown = view != null && view.progress == 100 && view.contentHeight > 0 && view.height > 0 }
                shown || compose.onAllNodes(hasText("Deep words", substring = true)).fetchSemanticsNodes().isNotEmpty()
            }
            backToTheList()
        }
    }

    @Test
    fun aCutMessageSaysSo() {
        launchWith(FakeMessage(1, cut = true))
        open()
        await(app.text(R.string.message_cut))
    }

    @Test
    fun aMessageThatIsNotOnThePhoneSaysSo() {
        launchWith(FakeMessage(1, size = 1_000_000)) // too large to be loaded ahead
        app.servers.of(A).failWith(MailProblem.NO_CONNECTION)
        open()
        await(app.text(R.string.not_on_phone))
        app.servers.of(A).failWith(null)
        compose.onNodeWithText(app.text(R.string.try_again)).performClick()
        compose.waitUntilDoesNotExist(hasText(app.text(R.string.not_on_phone)), 10_000)
    }

    @Test
    fun aMessageDeletedOnTheServerSaysSo() {
        launchWith(FakeMessage(1, size = 1_000_000))
        app.servers.of(A).inbox.clear()
        open()
        await(app.text(R.string.problem_message_gone))
    }

    @Test
    fun attachmentsAreListedAndCanBeRead() {
        val pdf = AttachmentInfo("2", "../../Plan.pdf", "application/pdf", "base64", 2_000, null, false)
        launchWith(FakeMessage(1, attachments = listOf(pdf)))
        open()
        await("Plan.pdf")
        val attachment = runBlocking {
            val row = app.db.messages().attachments(app.db.messages().sharedInbox().first().single().id).single()
            assertFalse(row.loaded)
            assertEquals(null, app.engine.loadAttachment(row.id))
            row
        }
        val uri = attachmentUri(app.context, app.files, attachment)
        app.context.contentResolver.query(uri, null, null, null, null)!!.use {
            it.moveToFirst()
            assertEquals("Plan.pdf", it.getString(it.getColumnIndexOrThrow(OpenableColumns.DISPLAY_NAME)))
        }
        assertEquals("content of 2", app.context.contentResolver.openInputStream(uri)!!.use { String(it.readBytes()) })
    }

    @Test
    fun anEmbeddedImageThatWasNotLoadedIsOffered() {
        val photo = AttachmentInfo("2", "Photo.png", "image/png", "base64", 6 * 1024 * 1024, "photo@example.org", true)
        launchWith(FakeMessage(1, html = "<p>Look</p><img src='cid:photo@example.org'>", attachments = listOf(photo)))
        open()
        await("Photo.png")
    }
}
