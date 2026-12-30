package eu.clearmail.app.mail

import eu.clearmail.app.compose.parseMailto
import eu.clearmail.app.reader.cleanLink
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
        addresses.firstNotNullOfOrNull { link -> parseMailto(link)?.to?.takeIf { '@' in it }?.let { Unsubscribe.ByMail(link, it) } },
        addresses.firstNotNullOfOrNull { url -> cleanLink(url, "")?.host?.let { Unsubscribe.OnPage(url, it) } },
    )
}

private val homeNetwork = listOf("local", "localhost", "internal", "home.arpa", "lan", "box")
private val topLevel = Regex("[a-z][a-z0-9-]+")

/** Without a look at the address only where it leads out of the home network: whoever sends a message writes this header. */
private fun direct(address: String): Unsubscribe.Direct? {
    val url = address.toHttpUrlOrNull() ?: return null
    if (!url.isHttps || url.port != 443 || url.username.isNotEmpty() || url.password.isNotEmpty()) return null
    val host = url.host.removeSuffix(".")
    // No name on the internet ends in a number, but every written form of an IP address does.
    if ('.' !in host || !topLevel.matches(host.substringAfterLast('.')) || homeNetwork.any { host.endsWith(".$it") }) return null
    return Unsubscribe.Direct(address, host)
}
