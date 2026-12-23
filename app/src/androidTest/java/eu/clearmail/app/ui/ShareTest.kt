package eu.clearmail.app.ui

import android.content.ContentValues
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import eu.clearmail.app.MainActivity
import eu.clearmail.app.R
import eu.clearmail.app.compose.sharedContent
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val A = "a@example.org"

@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ShareTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val app = TestApp()
    private val dao = app.db.outgoing()
    private val own = "${app.context.packageName}.files"

    @After fun tearDown() = app.close()

    private fun await(text: String) = compose.waitUntilAtLeastOneExists(hasText(text, substring = true), 10_000)
    private fun intent(action: String) = Intent(app.context, MainActivity::class.java).setAction(action)
    private fun drafts() = runBlocking { dao.allIds().map { dao.get(it)!! } }

    @Test
    fun aLinkOpensAMessageButSendsNothing() {
        app.addAccount(A)
        app.launch(intent(Intent.ACTION_SENDTO).setData(Uri.parse("mailto:anna@example.org?subject=Hi&body=Text")))
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
        await("anna@example.org")
        app.recreate()
        compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
        assertEquals(listOf("anna@example.org", "Hi", "Text"), drafts().single().run { listOf(toList, subject, text) })
        assertTrue(app.sender.attempts.isEmpty())
    }

    @Test
    fun filesOfTheAppItselfAreNotAttached() {
        app.addAccount(A)
        val database = app.context.getDatabasePath("clearmail.db")
        val secret = File(app.context.filesDir, "mail/share-test").apply { parentFile!!.mkdirs(); writeText("secret") }
        try {
            val files = arrayListOf(
                Uri.fromFile(database), FileProvider.getUriForFile(app.context, own, secret), Uri.parse("content://0@$own/mail/share-test"),
            )
            val send = intent(Intent.ACTION_SEND_MULTIPLE).setType("*/*").putExtra(Intent.EXTRA_TEXT, "Look")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, files)
            assertEquals(0, sharedContent(send, own)!!.files.size)
            app.launch(send)
            await(app.text(R.string.file_not_attached))
            assertEquals("Look", drafts().single().text)
            assertTrue(runBlocking { dao.attachments(drafts().single().id) }.isEmpty())
        } finally {
            secret.delete()
        }
    }

    @Test
    fun withoutAnAccountTheSetupSaysWhy() {
        app.launch(intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Look"))
        await(app.text(R.string.account_first))
        assertTrue(drafts().isEmpty())
    }

    @Test
    fun otherIntentsAreNoMessage() {
        assertNull(sharedContent(Intent(Intent.ACTION_MAIN), own))
        assertNull(sharedContent(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.org")), own))
        val media = sharedContent(
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, MediaStore.Images.Media.EXTERNAL_CONTENT_URI).putExtra(Intent.EXTRA_SUBJECT, "a\nBcc: b"), own,
        )!!
        assertEquals(1, media.files.size)
        assertFalse('\n' in media.subject)
    }

    @Test
    fun picturesAreAttachedAndASecondShareLeavesTheFirstDraftAlone() {
        app.addAccount(A)
        val resolver = app.context.contentResolver
        val pictures = (1..2).map { i ->
            val values = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, "clearmail-test-$i.png"); put(MediaStore.MediaColumns.MIME_TYPE, "image/png") }
            resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)!!.also { uri -> resolver.openOutputStream(uri)!!.use { it.write(ByteArray(100 * i)) } }
        }
        try {
            app.launch(intent(Intent.ACTION_SEND_MULTIPLE).setType("image/*").putExtra(Intent.EXTRA_TEXT, "First")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(pictures)))
            compose.waitUntilAtLeastOneExists(hasTestTag("text"), 10_000)
            app.recreate()
            val first = drafts().single()
            compose.waitUntil(10_000) { app.graph.draftMaker.attaching.value.isEmpty() }
            assertEquals(listOf(100L, 200L), runBlocking { dao.attachments(first.id) }.map { it.size }.sorted())

            app.scenario!!.onActivity { it.startActivity(intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Second").addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)) }
            await("Second")
            assertEquals(listOf("First", "Second"), drafts().map { it.text }.sorted())
            assertEquals(2, runBlocking { dao.attachments(first.id) }.size)
        } finally {
            for (uri in pictures) resolver.delete(uri, null, null)
        }
    }
}
