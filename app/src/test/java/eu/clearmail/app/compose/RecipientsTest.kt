package eu.clearmail.app.compose

import eu.clearmail.app.mail.MailAddress
import org.junit.Assert.assertEquals
import org.junit.Test

class RecipientsTest {
    /** One character after the other, as from a keyboard. */
    private fun typed(text: String) = text.fold(Recipients()) { line, c -> line.typed(line.input + c) }
    private fun Recipients.addresses() = people.map { it.address }

    @Test
    fun aSeparatorFinishesAnAddress() {
        for (end in listOf(",", ";", " ", "\n")) {
            assertEquals(listOf("anna@example.org"), typed("anna@example.org$end").addresses())
            assertEquals("", typed("anna@example.org$end").input)
        }
        assertEquals(emptyList<String>(), typed("anna@example.org").addresses())
        assertEquals(listOf("a@example.org", "b@example.org"), typed("a@example.org, b@example.org,").addresses())
    }

    @Test
    fun aNameWithACommaIsOneRecipient() {
        val anna = listOf(MailAddress("anna@example.org", "Berg, Anna"))
        assertEquals(anna, typed("Berg, Anna <anna@example.org>").people)
        assertEquals(anna, Recipients().typed("Berg, Anna <anna@example.org>").people)
        assertEquals(anna, Recipients.of(Recipients(anna).toText()).people)
        assertEquals("Berg, anna@example.org", typed("Berg, anna@example.org").input)
    }

    @Test
    fun whatIsNoAddressStaysAsText() {
        assertEquals("nonsense,", typed("nonsense,").input)
        val line = typed("nonsense, anna@example.org").finished()
        assertEquals(listOf("anna@example.org"), line.addresses())
        assertEquals("nonsense", line.input)
        assertEquals("anna@example.org, nonsense", line.toText())
        assertEquals(line, Recipients.of(line.toText()))
    }

    @Test
    fun aPastedListIsTakenAtOnce() {
        assertEquals(listOf("a@example.org", "b@example.org"), Recipients().typed("a@example.org; b@example.org").addresses())
        // A keyboard that completes a word has not finished the address.
        assertEquals("anna@example.org", Recipients(input = "an").typed("anna@example.org").input)
    }

    @Test
    fun nobodyIsThereTwice() {
        assertEquals(1, typed("a@example.org,A@example.org,").people.size)
        assertEquals(1, typed("a@example.org,").with(MailAddress("A@EXAMPLE.org", "A")).people.size)
    }
}
