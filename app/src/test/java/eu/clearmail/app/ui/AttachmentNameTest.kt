package eu.clearmail.app.ui

import eu.clearmail.app.ui.message.safeFileName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentNameTest {
    @Test
    fun foldersAreCutOff() {
        assertEquals("evil.apk", safeFileName("../../evil.apk"))
        assertEquals("c.pdf", safeFileName("a/b\\c.pdf"))
    }

    @Test
    fun namesWithNothingLeftHaveAName() {
        for (name in listOf("", "  ", "..", ".", "a/", "\u202e")) assertEquals(name, "attachment", safeFileName(name))
    }

    @Test
    fun invisibleCharactersCannotHideTheEnding() {
        assertEquals("invoicefdp.apk", safeFileName("invoice\u202efdp.apk"))
        assertEquals("a b.pdf", safeFileName("a\u0000 b\n.pdf"))
        assertEquals("ab.pdf", safeFileName("a:*?\"<>|b.pdf"))
    }

    @Test
    fun longNamesKeepTheirEnding() {
        val name = safeFileName("a".repeat(300) + ".pdf")
        assertEquals(120, name.length)
        assertTrue(name.endsWith("a.pdf"))
        assertEquals(120, safeFileName("a." + "b".repeat(300)).length)
        val emoji = safeFileName("🎄".repeat(100) + ".pdf")
        assertTrue(emoji.length <= 120 && emoji.endsWith("🎄.pdf"))
    }

    @Test
    fun ordinaryNamesStay() = assertEquals("Rechnung März (2).pdf", safeFileName("Rechnung März (2).pdf"))
}
