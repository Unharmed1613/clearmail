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

    /** A list has one address. More would be mail to others in the name of the user. */
    @Test
    fun onlyOneRecipientAndNoNameThatHidesIt() {
        for (link in listOf(
            "mailto:a@example.org,b@example.org", "mailto:a@example.org?to=b@example.org", "mailto:?to=a@example.org&to=b@example.org",
            "mailto:a@example.org,nonsense", "mailto:nobody",
        )) assertEquals(link, emptyList<String>(), ways("<$link>"))
        val link = "mailto:%22unsubscribe@shop.example%22%20%3Cu@example.org%3E"
        assertEquals(listOf("mail u@example.org $link"), ways("<$link>"))
        assertEquals(listOf("mail u@example.org mailto:?to=u@example.org"), ways("<mailto:?to=u@example.org>"))
    }

    /** The browser must not read another name than the one in the question. */
    @Test
    fun thePageThatOpensIsTheOneThatIsNamed() {
        for (host in listOf("stra\u00DFe.example", "a\u200Db.example", "B\u00FCcher.example")) {
            for (way in waysToUnsubscribe("<https://$host/u?utm_source=x>", null)) {
                way as Unsubscribe.OnPage
                assertEquals("https://${way.host}/u?utm_source=x", way.url)
            }
        }
    }

    @Test
    fun noPageInTheHomeNetworkOrBehindAName() {
        for (host in listOf("192.168.1.1", "[fe80::1]", "router", "nas.local", "fritz.box", "shop.example@evil.example")) {
            assertEquals(host, emptyList<String>(), ways("<http://$host/u>"))
        }
        assertEquals(listOf("page n.example.org https://n.example.org:8443/u"), ways("<https://n.example.org:8443/u>"))
    }
}
