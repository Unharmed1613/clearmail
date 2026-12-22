package eu.clearmail.app.reader

import java.net.IDN

/** What makes a link suspicious. */
enum class LinkWarning { OTHER_HOST_SHOWN, LOOKALIKE_HOST, HIDDEN_HOST, NOT_ENCRYPTED }

/** [target] opens. [host] is null for addresses and phone numbers. [removed]: number of tracking parameters taken out. */
data class CleanLink(val target: String, val host: String?, val removed: Int, val warnings: Set<LinkWarning>)

private val tracking = setOf(
    "gclid", "dclid", "fbclid", "msclkid", "igshid", "mc_cid", "mc_eid", "mkt_tok", "_hsenc", "_hsmi", "vero_id",
)

private val ignoredInLinks = Regex("[\\u0000-\\u001F\\u007F]")
private val invisible = Regex("\\p{Cf}")

/** Splits as browsers do: any number of slashes in either direction may follow the scheme, and a backslash ends the host. */
private val webAddress = Regex("(https?):[/\\\\]*([^/\\\\?#]+)([^?#]*)(\\?[^#]*)?(#.*)?", RegexOption.IGNORE_CASE)
private val numericHost = Regex("\\[.*]|(0x[0-9a-f]*|[0-9]+)(\\.(0x[0-9a-f]*|[0-9]+))*\\.?", RegexOption.IGNORE_CASE)

private val shownAddress = Regex("(?:https?://|\\bwww\\.)[^\\s<>\"]+", RegexOption.IGNORE_CASE)
private val shownDomain = Regex("[\\p{L}\\p{N}-]+(\\.[\\p{L}\\p{N}-]+)*\\.\\p{L}{2,}(/\\S*)?")
private val fileEndings = setOf("pdf", "doc", "docx", "xls", "xlsx", "jpg", "png", "txt", "html", "ics")

/** Null: the address is of a kind that a message may not open. */
fun cleanLink(href: String, shownText: String): CleanLink? {
    val address = href.replace(ignoredInLinks, "").trim()
    val scheme = address.substringBefore(':', "").lowercase()
    if (scheme == "mailto" || scheme == "tel") return CleanLink(address, null, 0, emptySet())

    val parts = webAddress.matchEntire(address)?.groupValues ?: return null
    val (_, _, authority, path, query, fragment) = parts
    val host = hostIn(authority) ?: return null

    val warnings = buildSet {
        if (host.hidden) add(LinkWarning.HIDDEN_HOST)
        if (host.name.split('.').any { it.startsWith("xn--") }) add(LinkWarning.LOOKALIKE_HOST)
        if (scheme == "http") add(LinkWarning.NOT_ENCRYPTED)
        if (hostsShown(shownText).any { !sameSite(it, host.name) }) add(LinkWarning.OTHER_HOST_SHOWN)
    }
    val parameters = query.removePrefix("?").split('&')
    val kept = parameters.filterNot(::isTracking)
    val removed = parameters.size - kept.size
    val shortQuery = if (removed == 0) query else if (kept.isEmpty()) "" else kept.joinToString("&", "?")
    return CleanLink("$scheme://${host.authority}$path$shortQuery$fragment", host.name, removed, warnings)
}

private operator fun List<String>.component6() = this[5]

private fun isTracking(parameter: String): Boolean {
    val name = parameter.substringBefore('=').lowercase()
    return name.startsWith("utm_") || name in tracking
}

/** [authority]: as it goes into the link, with the host in the form the network uses. */
private class Host(val name: String, val authority: String, val hidden: Boolean)

private fun hostIn(authority: String): Host? {
    val user = authority.substringBeforeLast('@', "")
    val server = authority.substringAfterLast('@')
    val written = if (server.startsWith('[')) server.substringBefore(']') + "]" else server.substringBefore(':')
    if (written.isEmpty() || written == "]") return null
    val plain = written.all { it.code in 0x21..0x7E }
    // What is shown is what opens, so letters from other scripts also go into the link in their ASCII form.
    val name = if (plain) written.lowercase() else toAscii(written) ?: return null
    val prefix = if ('@' in authority) "$user@" else ""
    val target = if (plain) authority else prefix + name + server.removePrefix(written)
    return Host(name, target, hidden = '@' in authority || '%' in written || numericHost.matches(name))
}

private fun toAscii(host: String): String? = try {
    IDN.toASCII(host, IDN.ALLOW_UNASSIGNED).lowercase().takeIf { name -> name.isNotEmpty() && name.all { it.code in 0x21..0x7E } }
} catch (_: IllegalArgumentException) {
    null
}

/** The hosts a reader sees in the text of a link. File names such as "Invoice.pdf" are none. */
private fun hostsShown(text: String): List<String> {
    val visible = text.replace(invisible, "").trim()
    val whole = visible.takeIf { shownDomain.matches(it) && it.substringBefore('/').substringAfterLast('.').lowercase() !in fileEndings }
    return (shownAddress.findAll(visible).map { it.value } + listOfNotNull(whole)).mapNotNull { address ->
        val url = if (address.startsWith("http", ignoreCase = true) && "://" in address) address else "https://$address"
        webAddress.matchEntire(url)?.let { hostIn(it.groupValues[2]) }?.name?.trimEnd('.', ',', ')')
    }.toList()
}

private fun sameSite(shown: String, target: String): Boolean {
    val a = shown.removePrefix("www.")
    val b = target.trimEnd('.').removePrefix("www.")
    return a == b || a.endsWith(".$b") || b.endsWith(".$a")
}
