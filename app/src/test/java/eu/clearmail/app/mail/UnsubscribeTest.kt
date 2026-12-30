package eu.clearmail.app.mail

import org.junit.Assert.assertEquals
import org.junit.Test

private const val ONE_CLICK = "List-Unsubscribe=One-Click"

class UnsubscribeTest {
    private fun ways(header: String?, post: String? = ONE_CLICK) = waysToUnsubscribe(header, post).map {
        when (it) {
            is Unsubscribe.Direct -> "direct ${it.host} ${it.url}"
            is Unsubscribe.ByMail -> "mail ${it.address} ${it.link}"
            is Unsubscribe.OnPage -> "page ${it.host} ${it.url}"
        }
    }

    @Test
    fun directlyOnlyIfTheSenderSaysSo() {
        val url = "https://n.example.org/u?id=1"
        assertEquals(listOf("direct n.example.org $url", "page n.example.org $url"), ways("<$url>"))
        assertEquals(listOf("page n.example.org $url"), ways("<$url>", null))
        assertEquals(listOf("page n.example.org $url"), ways("<$url>", "Something=Else"))
    }

    @Test
    fun theBestWayComesFirst() = assertEquals(
        listOf("direct n.example.org https://n.example.org/u", "mail u@example.org mailto:u@example.org?subject=stop", "page n.example.org https://n.example.org/u"),
        ways("<mailto:u@example.org?subject=stop>, <https://n.example.org/u>", " list-unsubscribe=one-click "),
    )

    @Test
    fun ofSeveralAddressesTheFirstCounts() = assertEquals(
        listOf("mail a@example.org mailto:a@example.org", "page a.example.org http://a.example.org/"),
        ways("<mailto:a@example.org>,<mailto:b@example.org>,<http://a.example.org/>,<https://b.example.org/>", null),
    )

    @Test
    fun aMailAddressIsNeverADirectWay() = assertEquals(listOf("mail u@example.org mailto:u@example.org"), ways("<mailto:u@example.org>"))

    @Test
    fun withoutEncryptionOnlyThePage() = assertEquals(listOf("page n.example.org http://n.example.org/u"), ways("<http://n.example.org/u>"))

    @Test
    fun spaceInAnAddressIsTakenOut() =
        assertEquals("direct n.example.org https://n.example.org/u?id=12", ways("< https://n.example.org/u?id=1\t 2 >").first())

    @Test
    fun whatIsNoWay() {
        for (header in listOf("https://n.example.org/u", "<javascript:alert(1)>", "<ftp://x.example/>", "<mailto:>", "<mailto:?subject=x>", "<>", "", null)) {
            assertEquals(header.toString(), emptyList<String>(), ways(header))
        }
    }

    /** Whoever sends a message must not be able to make the phone talk to the devices around it. */
    @Test
    fun neverDirectlyIntoTheHomeNetwork() {
        val hosts = listOf(
            "192.168.1.1", "[fe80::1]", "0x7f.1", "2130706433", "router", "router.", "nas.local", "nas.local.", "fritz.box", "a.localhost",
            "a.internal", "a.home.arpa", "a.lan", "u:p@n.example.org", "u@n.example.org", "n.example.org:8443",
        )
        for (host in hosts) assertEquals(host, 0, ways("<https://$host/u>").count { it.startsWith("direct") })
    }
}
