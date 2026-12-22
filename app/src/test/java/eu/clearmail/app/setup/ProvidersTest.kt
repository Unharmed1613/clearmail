package eu.clearmail.app.setup

import eu.clearmail.app.mail.Security.STARTTLS
import eu.clearmail.app.mail.Security.TLS
import eu.clearmail.app.mail.ServerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProvidersTest {
    private fun check(email: String, incoming: ServerConfig, outgoing: ServerConfig, hint: SetupHint?) =
        assertEquals(email, Lookup.Found(incoming, outgoing, hint), builtInProvider(email))

    @Test
    fun gmx() {
        for (ending in listOf("net", "de", "at", "ch", "eu", "biz", "org", "info")) {
            val mail = "max@gmx.$ending"
            check(
                mail,
                ServerConfig("imap.gmx.net", 993, TLS, mail),
                ServerConfig("mail.gmx.net", 465, TLS, mail),
                SetupHint.ENABLE_IMAP,
            )
        }
    }

    @Test
    fun webDe() = check(
        "Max@WEB.DE",
        ServerConfig("imap.web.de", 993, TLS, "Max"),
        ServerConfig("smtp.web.de", 465, TLS, "Max"),
        SetupHint.ENABLE_IMAP,
    )

    @Test
    fun posteo() {
        for (mail in listOf("max@posteo.de", "max@posteo.net", "max@posteo.at")) {
            check(mail, ServerConfig("posteo.de", 993, TLS, mail), ServerConfig("posteo.de", 465, TLS, mail), null)
        }
    }

    @Test
    fun mailboxOrg() = check(
        "max@mailbox.org",
        ServerConfig("imap.mailbox.org", 993, TLS, "max@mailbox.org"),
        ServerConfig("smtp.mailbox.org", 465, TLS, "max@mailbox.org"),
        null,
    )

    @Test
    fun icloud() {
        for (domain in listOf("icloud.com", "me.com", "mac.com")) {
            check(
                "max@$domain",
                ServerConfig("imap.mail.me.com", 993, TLS, "max"),
                ServerConfig("smtp.mail.me.com", 587, STARTTLS, "max@$domain"),
                SetupHint.APP_PASSWORD,
            )
        }
    }

    @Test
    fun yahoo() {
        val domains = listOf("de", "com", "fr", "it", "es", "co.uk").map { "yahoo.$it" } + listOf("ymail.com", "rocketmail.com")
        for (domain in domains) {
            check(
                "max@$domain",
                ServerConfig("imap.mail.yahoo.com", 993, TLS, "max@$domain"),
                ServerConfig("smtp.mail.yahoo.com", 465, TLS, "max@$domain"),
                SetupHint.APP_PASSWORD,
            )
        }
    }

    @Test
    fun gmail() {
        for (mail in listOf("max@gmail.com", "max@googlemail.com")) {
            check(
                mail,
                ServerConfig("imap.gmail.com", 993, TLS, mail),
                ServerConfig("smtp.gmail.com", 465, TLS, mail),
                SetupHint.APP_PASSWORD,
            )
        }
    }

    @Test
    fun microsoftNeedsOAuth() {
        val domains = listOf("outlook.com", "outlook.de", "hotmail.com", "hotmail.de", "live.com", "live.de", "msn.com")
        for (domain in domains) assertEquals(domain, Lookup.NeedsOAuth, builtInProvider("max@$domain"))
    }

    @Test
    fun otherDomainsAreNotInTheList() = assertNull(builtInProvider("max@example.org"))

    @Test
    fun domains() {
        assertEquals("web.de", domainOf("Max@WEB.DE"))
        assertEquals("xn--mller-kva.example", domainOf("max@müller.example"))
        assertEquals("web.de", domainOf("  max@web.de "))
        for (noAddress in listOf("", "max", "@web.de", "a@b", "a@b@web.de", "a b@web.de", "a@web..de", "a@.de", "a@web.de/x")) {
            assertNull(noAddress, domainOf(noAddress))
        }
    }

    @Test
    fun aServerConfigNeverShowsItsUserName() {
        assertEquals("ServerConfig(imap.example.org:993 TLS)", ServerConfig("imap.example.org", 993, TLS, "max").toString())
    }
}
