package eu.clearmail.app.sync

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PreviewTest {
    @Test
    fun quotesAndWhitespaceAreLeftOut() =
        assertEquals("Hallo Max, bis Montag! Anna", previewOf(null, "> alt\r\nHallo  Max,\r\n\r\n\tbis Montag!\n>> älter\nAnna\n"))

    @Test
    fun atMost140Characters() {
        assertEquals(140, previewOf(null, "a".repeat(500)).length)
        // An emoji at the cut is left out, not halved.
        assertFalse(previewOf(null, "a".repeat(139) + "🎄").last().isSurrogate())
    }

    @Test
    fun withoutATextVersionTheHtmlIsUsed() =
        assertEquals("Hallo & tschüss", previewOf("<style>p{color:red}</style><p>Hallo &amp;</p><p>tschüss</p><script>x()</script>", null))

    @Test
    fun nothingGivesNothing() = assertEquals("", previewOf(null, null))
}
