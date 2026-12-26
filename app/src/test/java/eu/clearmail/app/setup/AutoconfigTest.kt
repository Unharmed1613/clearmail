package eu.clearmail.app.setup

import eu.clearmail.app.mail.Security.STARTTLS
import eu.clearmail.app.mail.Security.TLS
import eu.clearmail.app.mail.ServerConfig
import java.net.InetAddress
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private const val MAIL = "max@example.org"

class AutoconfigTest {
    private val certificate = HeldCertificate.Builder().addSubjectAlternativeName("autoconfig.example.org").build()
    private val server = MockWebServer()
    private lateinit var client: OkHttpClient
    private val records = mutableMapOf<Pair<String, Int>, List<DnsRecord>>()
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())

    private fun service(name: String, host: String, port: Int) {
        records["$name._tcp.example.org" to DNS_SRV] = listOf(DnsRecord(host, port, 0, 0))
    }

    private fun noAutoconfig() = server.enqueue(MockResponse(code = 404))

    @Before
    fun setUp() {
        val tls = HandshakeCertificates.Builder()
            .heldCertificate(certificate).addTrustedCertificate(certificate.certificate).build()
        server.useHttps(tls.sslSocketFactory())
        server.start()
        client = OkHttpClient.Builder()
            .sslSocketFactory(tls.sslSocketFactory(), tls.trustManager)
            .dns(object : Dns {
                override fun lookup(hostname: String) = listOf(InetAddress.getByName("127.0.0.1"))
            })
            .build()
    }

    @After
    fun tearDown() = server.close()

    private fun autoconfig(timeoutMillis: Long = 10_000) = Autoconfig(client, { name, type ->
        asked += name
        records[name to type]?.let { dnsAnswer(name, type, *it.toTypedArray()) }
    }, port = server.port, timeoutMillis = timeoutMillis)

    private fun lookup(email: String = MAIL, timeoutMillis: Long = 10_000) = runBlocking { autoconfig(timeoutMillis).lookup(email) }

    private fun config(incoming: String, outgoing: String = SMTP) =
        """<?xml version="1.0"?><clientConfig version="1.1"><emailProvider id="example.org">$incoming$outgoing</emailProvider></clientConfig>"""

    private fun imap(socket: String, host: String = "imap.example.org", auth: String = "password-cleartext", user: String = "%EMAILADDRESS%") =
        """<incomingServer type="imap"><hostname>$host</hostname><port>993</port><socketType>$socket</socketType>
           <authentication>$auth</authentication><username>$user</username></incomingServer>"""

    @Test
    fun placeholdersAreFilledIn() {
        fun userFor(placeholder: String) = parseAutoconfig(config(imap("SSL", user = placeholder)), MAIL)!!.incoming.username
        assertEquals(MAIL, userFor("%EMAILADDRESS%"))
        assertEquals("max", userFor("%EMAILLOCALPART%"))
        assertEquals("max.example.org", userFor("%EMAILLOCALPART%.%EMAILDOMAIN%"))
        assertEquals("imap.example.org", parseAutoconfig(config(imap("SSL", host = "imap.%EMAILDOMAIN%")), MAIL)!!.incoming.host)
    }

    @Test
    fun sslBecomesTls() {
        val found = parseAutoconfig(config(imap("SSL")), MAIL)!!
        assertEquals(ServerConfig("imap.example.org", 993, TLS, MAIL), found.incoming)
        assertEquals(ServerConfig("smtp.example.org", 465, TLS, MAIL), found.outgoing)
        assertNull(found.hint)
    }

    @Test
    fun aServerWithoutEncryptionIsSkipped() {
        val xml = config(imap("plain", host = "plain.example.org") + imap("STARTTLS", host = "safe.example.org"))
        val incoming = parseAutoconfig(xml, MAIL)!!.incoming
        assertEquals("safe.example.org", incoming.host)
        assertEquals(STARTTLS, incoming.security)
    }

    @Test
    fun onlyOAuthOnlyPop3AndNoXmlGiveNothing() {
        assertNull(parseAutoconfig(config(imap("SSL", auth = "OAuth2")), MAIL))
        assertNull(parseAutoconfig(config(imap("SSL").replace("type=\"imap\"", "type=\"pop3\"")), MAIL))
        assertNull(parseAutoconfig("<html><body><p>Not found<br></body></html>", MAIL))
        assertNull(parseAutoconfig("", MAIL))
        assertNull(parseAutoconfig(config(imap("SSL"), outgoing = ""), MAIL))
    }

    @Test
    fun aServerWithAPasswordNextToOAuthIsTaken() {
        val both = imap("SSL").replace("<authentication>", "<authentication>OAuth2</authentication><authentication>")
        assertEquals("imap.example.org", parseAutoconfig(config(both), MAIL)!!.incoming.host)
    }

    @Test
    fun nonsenseHostsAndPortsAreRefused() {
        assertNull(parseAutoconfig(config(imap("SSL", host = "a b/c")), MAIL))
        assertNull(parseAutoconfig(config(imap("SSL").replace("993", "99999")), MAIL))
        assertNull(parseAutoconfig(config(imap("SSL", user = "max\r\nLOGOUT")), MAIL)?.incoming?.username?.takeIf { '\n' in it })
    }

    @Test
    fun theRequestDoesNotNameTheAddress() {
        server.enqueue(MockResponse(body = config(imap("SSL"))))

        assertTrue(lookup() is Lookup.Found)

        val request = server.takeRequest()
        assertEquals("/mail/config-v1.1.xml", request.target)
        assertEquals("autoconfig.example.org", request.url.host)
        assertEquals("https", request.url.scheme)
        assertFalse(request.headers.toString().contains("max"))
        assertFalse(request.headers.toString().contains("clearmail"))
    }

    @Test
    fun aRedirectToHttpIsNotFollowed() {
        server.enqueue(MockResponse.Builder().code(302).setHeader("Location", "http://autoconfig.example.org:${server.port}/x").build())
        server.enqueue(MockResponse(body = config(imap("SSL"))))

        assertEquals(Lookup.Unknown, lookup())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun notFoundTooLateOrTooLargeIsUnknown() {
        server.enqueue(MockResponse(code = 404, body = config(imap("SSL"))))
        assertEquals(Lookup.Unknown, lookup())

        server.enqueue(MockResponse.Builder().body(config(imap("SSL"))).headersDelay(5, TimeUnit.SECONDS).build())
        assertEquals(Lookup.Unknown, lookup(timeoutMillis = 300))

        server.enqueue(MockResponse(body = config(imap("SSL")) + " ".repeat(256 * 1024)))
        assertEquals(Lookup.Unknown, lookup())
    }

    @Test
    fun theTimeLimitIsTenSeconds() = assertEquals(10_000L, LOOKUP_TIMEOUT_MILLIS)

    @Test
    fun providersInTheListAreNotAskedFor() {
        assertTrue(lookup("max@web.de") is Lookup.Found)
        assertEquals(Lookup.NeedsOAuth, lookup("max@hotmail.de"))
        assertEquals(Lookup.Unknown, lookup("max"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun theDnsNamesTheServersWhenTheDomainDoesNotAnswer() {
        noAutoconfig()
        service("_imaps", "mail.example.net", 993)
        service("_submission", "mail.example.net", 587)

        assertEquals(
            Lookup.Found(
                ServerConfig("mail.example.net", 993, TLS, MAIL), ServerConfig("mail.example.net", 587, STARTTLS, MAIL), hint = null,
            ),
            lookup(),
        )
        assertFalse(asked.any { "max" in it })
    }

    @Test
    fun encryptedFromTheStartComesFirst() {
        noAutoconfig()
        service("_imap", "old.example.net", 143)
        service("_imaps", "new.example.net", 993)
        service("_submission", "old.example.net", 587)
        service("_submissions", "new.example.net", 465)
        val found = lookup() as Lookup.Found
        assertEquals(ServerConfig("new.example.net", 993, TLS, MAIL), found.incoming)
        assertEquals(ServerConfig("new.example.net", 465, TLS, MAIL), found.outgoing)

        noAutoconfig()
        records.remove("_imaps._tcp.example.org" to DNS_SRV)
        assertEquals(ServerConfig("old.example.net", 143, STARTTLS, MAIL), (lookup() as Lookup.Found).incoming)
    }

    @Test
    fun aServiceThatIsNotOfferedOrHalfOfThemIsUnknown() {
        noAutoconfig()
        service("_imaps", "mail.example.net", 993)
        assertEquals(Lookup.Unknown, lookup())

        noAutoconfig()
        service("_submission", "", 0) // a single dot: not offered
        assertEquals(Lookup.Unknown, lookup())
    }

    @Test
    fun hetznerIsKnownByItsMailServer() {
        noAutoconfig()
        records["example.org" to DNS_MX] = listOf(DnsRecord("www1.your-server.de", 0, 10, 0))
        val found = lookup() as Lookup.Found
        assertEquals(ServerConfig("mail.your-server.de", 993, TLS, MAIL), found.incoming)
        assertEquals(ServerConfig("mail.your-server.de", 465, TLS, MAIL), found.outgoing)

        noAutoconfig()
        records["example.org" to DNS_MX] = listOf(DnsRecord("not-your-server.de", 0, 10, 0))
        assertEquals(Lookup.Unknown, lookup())
    }

    @Test
    fun theDnsIsNotAskedWhenTheDomainAnswers() {
        server.enqueue(MockResponse(body = config(imap("SSL"))))
        assertTrue(lookup() is Lookup.Found)
        assertTrue(asked.isEmpty())
    }

    private companion object {
        const val SMTP = """<outgoingServer type="smtp"><hostname>smtp.example.org</hostname><port>465</port>
            <socketType>SSL</socketType><authentication>password-cleartext</authentication>
            <username>%EMAILADDRESS%</username></outgoingServer>"""
    }
}
