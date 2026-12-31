package eu.clearmail.app.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FtsQueryTest {
    @Test
    fun everyWordIsSoughtByItsBeginning() {
        assertEquals("anna* berg*", ftsQuery("Anna Berg"))
        assertEquals("max* example* org*", ftsQuery("max@example.org"))
        assertEquals("müller*", ftsQuery(" Müller "))
        assertEquals("müller*", ftsQuery("Mu\u0308ller")) // the same letter in two parts
        assertEquals("2026*", ftsQuery("(2026)"))
    }

    /** The index ends a word at each mark, and Chinese has no spaces. */
    @Test
    fun whatTheIndexTakesApartIsSoughtInARow() {
        assertEquals("\"च ब*\"", ftsQuery("चाबी"))
        assertEquals("\"钥 匙*\" 5*", ftsQuery("钥匙 5"))
        assertEquals("\"我 的 a*\"", ftsQuery("我的A"))
        assertEquals("书*", ftsQuery("书"))
    }

    @Test
    fun signsOfTheQueryLanguageMeanNothing() {
        assertEquals("not* x* or* y*", ftsQuery("NOT x OR \"y*\""))
        assertEquals("subject* a*", ftsQuery("subject:a"))
    }

    @Test
    fun nothingToSearchForIsNull() {
        for (text in listOf("", "  ", "-", "\"", "*", "😀", "\u0000")) assertNull(text, ftsQuery(text))
    }

    @Test
    fun wordsForTheServerStayWhole() {
        assertEquals(listOf("max@example.org", "Müller"), searchWords("max@example.org  Müller\n"))
        assertEquals(listOf("a", "b"), searchWords("a\u0000b"))
        assertEquals(listOf("Rechnung", "Müller", "Anna"), searchWords("\"Rechnung\" - Mu\u0308ller, (Anna) 😀"))
        assertEquals(listOf("हिन्दी"), searchWords("हिन्दी"))
        assertEquals(emptyList<String>(), searchWords("\" - *"))
        assertEquals(5, searchWords("a b c d e f g").size)
        assertEquals(100, searchWords("x".repeat(500)).single().length)
        assertTrue(searchWords("x".repeat(99) + "😀").single().none { it.isSurrogate() })
    }
}
