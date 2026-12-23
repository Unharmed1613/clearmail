package eu.clearmail.app.compose

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MailtoTest {
    private fun parse(uri: String) = checkNotNull(parseMailto(uri))

    @Test
    fun allFieldsAreRead() {
        val link = parse("mailto:anna@example.org?subject=Hallo%20Welt&body=a%0D%0Ab&cc=max@example.org&BCC=eva@example.org")
        assertEquals(
            listOf("anna@example.org", "max@example.org", "eva@example.org", "Hallo Welt", "a\nb"),
            listOf(link.to, link.cc, link.bcc, link.subject, link.text),
        )
    }

    @Test
    fun aPlusStaysAPlus() {
        val link = parse("MAILTO:anna+x@example.org?subject=1+1%2B1")
        assertEquals(listOf("anna+x@example.org", "1+1+1"), listOf(link.to, link.subject))
    }

    @Test
    fun severalRecipients() {
        val link = parse("mailto:a@example.org,b@example.org%2Cc@example.org?to=d@example.org")
        assertEquals(listOf("a", "b", "c", "d"), Recipients.of(link.to).people.map { it.address.first().toString() })
        assertEquals("d@example.org", parse("mailto:?to=d@example.org").to)
    }

    @Test
    fun aLinkAttachesNothing() {
        val link = parse("mailto:a@example.org?attach=/data/x&attachment=file:///data/x")
        assertEquals(0, link.files.size)
        assertEquals("", link.text + link.subject + link.cc)
    }

    @Test
    fun aLineBreakCannotAddAHeader() {
        assertEquals("a Bcc: eva@example.org", parse("mailto:?subject=a%0ABcc:%20eva@example.org").subject)
        assertEquals("a@example.org Bcc: b", parse("mailto:a@example.org%0D%0ABcc:%20b").to)
    }

    @Test
    fun brokenCodesDoNoHarm() {
        assertEquals("%zz%", parse("mailto:?subject=%zz%").subject)
        assertEquals("%4", parse("mailto:?subject=%4").subject)
        assertEquals("ü€", parse("mailto:?subject=%C3%BC€").subject)
        parse("mailto:?subject=%FF%FE")
        assertEquals("", parse("mailto:").to)
        assertNull(parseMailto("https://example.org"))
    }
}
