package eu.clearmail.app.reader

import eu.clearmail.app.reader.LinkWarning.HIDDEN_HOST
import eu.clearmail.app.reader.LinkWarning.LOOKALIKE_HOST
import eu.clearmail.app.reader.LinkWarning.NOT_ENCRYPTED
import eu.clearmail.app.reader.LinkWarning.OTHER_HOST_SHOWN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CleanLinkTest {
    private fun clean(href: String, text: String = "Here") = cleanLink(href, text)!!
    private fun warnings(href: String, text: String = "Here") = clean(href, text).warnings

    @Test
    fun trackingIsRemovedAndTheRestStays() {
        val link = clean("https://example.org/a?id=5&utm_source=x&fbclid=y#t", "More")
        assertEquals("https://example.org/a?id=5#t", link.target)
        assertEquals("example.org", link.host)
        assertEquals(2, link.removed)
        assertEquals("https://example.org/a", clean("https://example.org/a?UTM_Medium=x").target)
    }

    @Test
    fun aLinkWithoutTrackingStaysAsItIs() {
        val href = "https://example.org/?q=a%20b&x"
        assertEquals(CleanLink(href, "example.org", 0, emptySet()), clean(href, "More"))
    }

    @Test
    fun anotherHostInTheTextIsNamed() {
        assertEquals(setOf(OTHER_HOST_SHOWN), warnings("https://evil.example/login", "www.bank.example"))
        assertEquals(setOf(OTHER_HOST_SHOWN), warnings("https://evil.example/", "Go to https://bank.example/login now"))
        assertEquals(setOf(OTHER_HOST_SHOWN), warnings("https://bank.example.evil.example/", "bank.example"))
        assertEquals(setOf(OTHER_HOST_SHOWN), warnings("https://evil.example/", "bank\u200b.example"))
    }

    @Test
    fun theSameSiteInTheTextIsFine() {
        assertEquals(emptySet<LinkWarning>(), warnings("https://www.bank.example/x", "bank.example"))
        assertEquals(emptySet<LinkWarning>(), warnings("https://mail.bank.example/x", "https://bank.example/y"))
        assertEquals(emptySet<LinkWarning>(), warnings("https://example.org/f", "Invoice.pdf"))
        assertEquals(emptySet<LinkWarning>(), warnings("https://example.org/f", "All the news. Read on"))
    }

    @Test
    fun hiddenHostsAreFound() {
        val link = clean("https://bank.example@evil.example/")
        assertEquals("evil.example", link.host)
        assertEquals(setOf(HIDDEN_HOST), link.warnings)
        for (address in listOf("192.0.2.7", "3221225991", "0xC0.0.2.7", "[2001:db8::1]")) {
            assertEquals(address, setOf(HIDDEN_HOST), warnings("https://$address/"))
        }
        assertEquals("evil.example", clean("https://evil.example\\@bank.example/").host)
        assertEquals("evil.example", clean("https:/\\evil.example/").host)
        assertEquals("evil.example", clean("https://ev\nil.example/").host)
    }

    @Test
    fun lookalikesAreShownInTheirRealForm() {
        val link = clean("https://xn--bnk-5cd.example/")
        assertEquals("xn--bnk-5cd.example", link.host)
        assertEquals(setOf(LOOKALIKE_HOST), link.warnings)
        val cyrillic = clean("https://b\u0430nk.example/", "bank.example")
        assertEquals("xn--bnk-6cd.example", cyrillic.host)
        assertEquals("https://xn--bnk-6cd.example/", cyrillic.target)
        assertEquals(setOf(LOOKALIKE_HOST, OTHER_HOST_SHOWN), cyrillic.warnings)
    }

    @Test
    fun plainHttpIsNamed() = assertEquals(setOf(NOT_ENCRYPTED), warnings("http://example.org/"))

    @Test
    fun onlyLinksForPeopleOpen() {
        for (href in listOf("javascript:alert(1)", "java\nscript:alert(1)", "intent://x", "file:///x", "content://x", "data:text/html,x", "", "#top", "/a", "https://")) {
            assertNull(href, cleanLink(href, "Here"))
        }
    }

    @Test
    fun addressesAndNumbersStay() {
        assertEquals(CleanLink("mailto:anna@example.org", null, 0, emptySet()), clean("mailto:anna@example.org", "Anna"))
        assertEquals("tel:+49301234", clean("tel:+49301234").target)
    }
}
