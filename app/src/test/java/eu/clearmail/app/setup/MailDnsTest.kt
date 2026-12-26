package eu.clearmail.app.setup

import org.junit.Assert.assertEquals
import org.junit.Test

class MailDnsTest {
    private val service = DnsRecord("mail.example.net", 993, 0, 100)

    @Test
    fun servicesAndMailServersAreRead() {
        assertEquals(listOf(service), parseDnsAnswer(dnsAnswer("_imaps._tcp.example.org", DNS_SRV, service), DNS_SRV))
        val mx = DnsRecord("www1.your-server.de", 0, 10, 0)
        assertEquals(listOf(mx), parseDnsAnswer(dnsAnswer("example.org", DNS_MX, mx), DNS_MX))
    }

    @Test
    fun theBestComesFirst() {
        val late = service.copy(host = "late.example.net", priority = 20)
        val light = service.copy(host = "light.example.net", weight = 1)
        assertEquals(listOf(service, light, late), parseDnsAnswer(dnsAnswer("x.org", DNS_SRV, late, light, service), DNS_SRV))
    }

    @Test
    fun aNameMayPointBackIntoTheMessage() {
        // The answer ends with "mail" and a pointer to "example.org" in the question (offset 12).
        val answer = dnsAnswer("example.org", DNS_MX, DnsRecord("mail.", 0, 0, 0))
        val end = answer.size - 1
        val message = answer.copyOf(end) + byteArrayOf(0xC0.toByte(), 12)
        assertEquals("mail.example.org", parseDnsAnswer(message, DNS_MX).single().host)
    }

    @Test
    fun otherRecordsAreSkipped() = assertEquals(emptyList<DnsRecord>(), parseDnsAnswer(dnsAnswer("x.org", DNS_SRV, service), DNS_MX))

    @Test
    fun aBrokenAnswerGivesNothingAndEnds() {
        val whole = dnsAnswer("_imaps._tcp.example.org", DNS_SRV, service)
        for (length in 0 until whole.size) assertEquals(emptyList<DnsRecord>(), parseDnsAnswer(whole.copyOf(length), DNS_SRV))
        // A name that points to itself.
        val loop = dnsAnswer("example.org", DNS_MX, DnsRecord("", 0, 0, 0))
        val at = loop.size - 1
        assertEquals(emptyList<DnsRecord>(), parseDnsAnswer(loop.copyOf(at) + byteArrayOf(0xC0.toByte(), at.toByte()), DNS_MX))
    }
}
