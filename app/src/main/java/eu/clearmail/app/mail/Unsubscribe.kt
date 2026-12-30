package eu.clearmail.app.mail

import eu.clearmail.app.compose.parseMailto
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** How a newsletter can be ended, as its sender says. */
sealed interface Unsubscribe {
    /** One request is enough, without a page to look at (RFC 8058). */
    class Direct(val url: String, val host: String) : Unsubscribe

    /** [link]: starts with mailto. */
    class ByMail(val link: String, val address: String) : Unsubscribe
    class OnPage(val url: String, val host: String) : Unsubscribe
}

private const val ONE_CLICK = "List-Unsubscribe=One-Click"
private val inBrackets = Regex("<([^<>]*)>")
private val space = Regex("\\s+")

/** All ways the sender names, the best one first. [post]: the header List-Unsubscribe-Post. */
fun waysToUnsubscribe(header: String?, post: String?): List<Unsubscribe> {
    val addresses = inBrackets.findAll(header.orEmpty()).map { it.groupValues[1].replace(space, "") }.toList()
    return listOfNotNull(
        if (post?.trim().equals(ONE_CLICK, ignoreCase = true)) addresses.firstNotNullOfOrNull(::direct) else null,
        addresses.firstNotNullOfOrNull { link -> recipient(link)?.let { Unsubscribe.ByMail(link, it) } },
        addresses.firstNotNullOfOrNull { address -> onTheInternet(address)?.let { Unsubscribe.OnPage(it.toString(), it.name()) } },
    )
}

private val homeNetwork = listOf("local", "localhost", "internal", "home.arpa", "lan", "box")
private val topLevel = Regex("[a-z][a-z0-9-]+")

/** Only one, and without a name that could look like another address: the user is asked about what the mail really goes to. */
private fun recipient(link: String): String? {
    val to = parseAddresses(parseMailto(link)?.to ?: return null)
    return to.valid.singleOrNull()?.address?.takeIf { to.invalid.isEmpty() }
}

/** Without a look at the address only where it leads out of the home network: whoever sends a message writes this header. */
private fun direct(address: String): Unsubscribe.Direct? {
    val url = onTheInternet(address)?.takeIf { it.isHttps && it.port == 443 } ?: return null
    return Unsubscribe.Direct(url.toString(), url.name())
}

private fun onTheInternet(address: String): HttpUrl? {
    val url = address.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() } ?: return null
    val host = url.name()
    // No name on the internet ends in a number, but every written form of an IP address does.
    return url.takeIf { '.' in host && topLevel.matches(host.substringAfterLast('.')) && homeNetwork.none { host.endsWith(".$it") } }
}

/** As it is asked for, so nothing in it can look like another one. */
private fun HttpUrl.name() = host.removeSuffix(".")
