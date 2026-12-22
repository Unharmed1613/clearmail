package eu.clearmail.app.data

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BodyFilesTest {
    private val root = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "body-files-test")
    private val files = BodyFiles(root)

    @After
    fun tearDown() {
        root.deleteRecursively()
    }

    @Test
    fun fiveMegabytesComeBackTheSame() {
        val html = "<p>Grüße 🎄 äöü</p>".repeat(250_000)
        files.write(1, html, "Grüße 🎄")
        assertTrue(html.toByteArray().size > 5_000_000)
        assertEquals(StoredBody(html, "Grüße 🎄"), files.read(1))
    }

    @Test
    fun missingAndEmptyAreDifferent() {
        assertNull(files.read(1))
        files.write(1, null, "")
        assertEquals(StoredBody(null, ""), files.read(1))
    }

    @Test
    fun deletingRemovesTextAndAttachments() {
        for (id in 1L..2L) {
            files.write(id, "html", null)
            files.attachment(id, 7).writeText("pdf")
        }

        files.delete(listOf(1))

        assertNull(files.read(1))
        assertFalse(files.attachment(1, 7).exists())
        assertEquals(StoredBody("html", null), files.read(2))
        assertTrue(files.attachment(2, 7).exists())
    }

    @Test
    fun aHalfWrittenFileIsNeverRead() {
        files.write(1, "<p>long text</p>".repeat(100), null)
        val written = root.walkTopDown().first { it.isFile }

        // The app died while writing: only the temporary file exists.
        val temporary = File(written.path + ".tmp")
        temporary.writeBytes(written.readBytes().copyOf(50))
        written.delete()
        assertNull(files.read(1))

        // The storage lost the end of the file.
        temporary.renameTo(written)
        assertNull(files.read(1))
    }
}
