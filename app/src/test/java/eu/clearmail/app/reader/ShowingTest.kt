package eu.clearmail.app.reader

import eu.clearmail.app.data.StoredBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ShowingTest {
    private val mail = RenderedMail("<p>x</p>", emptyList(), false)
    private var rendered = 0
    private fun html(length: Int) = StoredBody("x".repeat(length), null)
    private fun show(body: StoredBody, original: Boolean = false) = showing(body, original) { rendered++; mail }

    @Test
    fun upToTheLimitItIsHtml() {
        assertSame(mail, (show(html(1_000_000)) as Showing.Html).mail)
    }

    @Test
    fun aboveTheLimitItIsTextUntilAsked() {
        assertTrue((show(html(1_000_001)) as Showing.Plain).canTryOriginal)
        assertEquals(0, rendered)
        assertSame(mail, (show(html(1_000_001), original = true) as Showing.Html).mail)
    }

    @Test
    fun whatCannotBeRenderedIsText() {
        for (error in listOf(IllegalStateException(), StackOverflowError(), OutOfMemoryError())) {
            val shown = showing(html(10), original = false) { throw error }
            assertEquals("$error", false, (shown as Showing.Plain).canTryOriginal)
        }
    }

    @Test
    fun aHugeTextHasNoOriginal() {
        assertEquals(false, (show(StoredBody(null, "x".repeat(3_000_000))) as Showing.Plain).canTryOriginal)
        assertEquals(0, rendered)
    }
}
