package eu.clearmail.app.mail

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private val ANNA = MailAddress("anna@example.org", "Berg, Anna")
private val MAX = MailAddress("max@example.org")

class AddressesTest {
    private fun check(text: String, valid: List<MailAddress>, invalid: List<String> = emptyList()) {
        val parsed = parseAddresses(text)
        assertEquals(text, valid.map { it.address to it.name }, parsed.valid.map { it.address to it.name })
        assertEquals(text, invalid, parsed.invalid)
    }

    @Test
    fun commaOrSemicolon() =
        check("anna@example.org; Max <max@example.org>", listOf(MailAddress("anna@example.org"), MAX.copy(name = "Max")))

    @Test
    fun aCommaInAQuotedName() = check("\"Berg, Anna\" <anna@example.org>, max@example.org", listOf(ANNA, MAX))

    @Test
    fun aCommaInANameWithoutQuotes() {
        check("Berg, Anna <anna@example.org>", listOf(ANNA))
        check("max@example.org, Berg, Anna <anna@example.org>", listOf(MAX, ANNA))
    }

    @Test
    fun aSemicolonNeverBelongsToAName() =
        check("anna; Max <max@example.org>", listOf(MAX.copy(name = "Max")), listOf("anna"))

    @Test
    fun theAddressAsItsOwnName() = check("max@example.org <max@example.org>", listOf(MAX))

    @Test
    fun domainsWithUmlauts() = check("anna@müller.example", listOf(MailAddress("anna@xn--mller-kva.example")))

    @Test
    fun whatIsNoAddressIsNamed() {
        check("anna, max@example.org", listOf(MAX), listOf("anna"))
        check("a b@example.org", emptyList(), listOf("a b@example.org"))
        check("Anna <anna>, max@example.org", listOf(MAX), listOf("Anna <anna>"))
        for (bad in listOf("@example.org", "max@", "max@localhost", "max@-a.example", "max@a..example", "mäx@example.org", "a@b@")) {
            assertNull(bad, normalAddress(bad))
        }
    }

    @Test
    fun nothing() {
        check("", emptyList())
        check(",; ,", emptyList())
    }

    @Test
    fun anOpenQuoteOrBracketIsAnOrdinaryCharacter() {
        check("\"Anna, max@example.org", listOf(MAX), listOf("\"Anna"))
        check("a < b, max@example.org", listOf(MAX), listOf("a < b"))
    }

    @Test
    fun hostileListsAreReadQuickly() {
        for (part in listOf("<", "\"", "\\\"", ",", "<a", "a,")) parseAddresses(part.repeat(65_536 / part.length))
    }

    @Test
    fun writtenAndReadBack() {
        val names = listOf("Berg, Anna", "Anna \"Änni\" Berg", "back\\slash", "a@b", "Jürgen Groß", "x; y <z>", "\\", "\"", null)
        val list = names.mapIndexed { i, name -> MailAddress("a$i@example.org", name) }
        assertEquals(list, parseAddresses(list.toText()).valid)
        assertEquals("Anna Berg <a@example.org>", listOf(MailAddress("a@example.org", "Anna\r\n Berg".replace("\n ", "\n"))).toText())
    }

    @Test
    fun withoutASeparatorNobodyIsLost() {
        val ben = MailAddress("ben@example.org", "Ben")
        val anna = MailAddress("anna@example.org", "Anna")
        check("Anna <anna@example.org> Ben <ben@example.org>", listOf(anna, ben))
        check("Anna <anna@example.org>\nBen <ben@example.org>\r\n", listOf(anna, ben))
        check("Anna <anna@example.org> ben@example.org", listOf(anna, MailAddress("ben@example.org")))
        check("anna@example.org\nben@example.org", listOf(MailAddress("anna@example.org"), MailAddress("ben@example.org")))
    }
}
