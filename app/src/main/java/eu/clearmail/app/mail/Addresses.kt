package eu.clearmail.app.mail

import java.net.IDN

data class MailAddress(val address: String, val name: String? = null) {
    override fun toString() = "MailAddress"
}

class ParsedAddresses(val valid: List<MailAddress>, val invalid: List<String>)

private val localPart = Regex("[A-Za-z0-9.!#$%&'*+/=?^_`{|}~-]+")
private val domain = Regex("[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?(\\.[A-Za-z0-9]([A-Za-z0-9-]*[A-Za-z0-9])?)+")
private val lineBreaks = Regex("[\\r\\n\\t]+")
private val control = Regex("\\p{Cc}")
private const val SPECIAL = ",;<>@\"\\"

/** On one line and without control characters, so that it can stand in a header. */
fun String.onOneLine() = replace(lineBreaks, " ").replace(control, "").trim()

/** The address as servers want it, with a domain in ASCII. Null: this is no address clearmail can write to. */
fun normalAddress(text: String): String? {
    val clean = text.trim()
    val at = clean.lastIndexOf('@')
    if (at < 1 || !localPart.matches(clean.substring(0, at))) return null
    val host = try {
        IDN.toASCII(clean.substring(at + 1))
    } catch (_: IllegalArgumentException) {
        return null
    }
    return if (domain.matches(host)) "${clean.substring(0, at)}@$host" else null
}

/** One entry of a list. [address] is what stood in angle brackets, if anything. */
private class Entry(val raw: String, val name: String, val address: String?, val quoted: Boolean, val end: Char?)

private fun entries(text: String): List<Entry> {
    val entries = mutableListOf<Entry>()
    val name = StringBuilder()
    var address: String? = null
    var quoted = false
    var start = 0
    var i = 0
    var quotesClose = true

    fun finish(end: Char?) {
        entries += Entry(text.substring(start, i).trim(), name.toString().trim(), address, quoted, end)
        name.clear()
        address = null
        quoted = false
        start = i + 1
    }
    while (i < text.length) {
        val c = text[i]
        if (address != null && !c.isWhitespace() && c != ',' && c != ';') {
            // Something follows without a separator. It must not swallow the address before it.
            finish(';')
            start = i
        }
        val end = when (c) {
            '"' -> if (quotesClose) closingQuote(text, i).also { quotesClose = it >= 0 } else -1
            '<' -> text.indexOfAny(charArrayOf('<', '>'), i + 1).takeIf { it >= 0 && text[it] == '>' } ?: -1
            else -> -1
        }
        when {
            c == ',' || c == ';' || c == '\n' || c == '\r' -> finish(c)
            end < 0 -> name.append(c)
            c == '"' -> {
                name.append(text.substring(i + 1, end).replace(escaped, "$1"))
                quoted = true
                i = end
            }
            else -> {
                address = text.substring(i + 1, end)
                i = end
            }
        }
        i++
    }
    finish(null)
    return entries
}

private val escaped = Regex("\\\\(.)", RegexOption.DOT_MATCHES_ALL)

private fun closingQuote(text: String, open: Int): Int {
    var i = open + 1
    while (i < text.length) {
        when (text[i]) {
            '\\' -> i++
            '"' -> return i
        }
        i++
    }
    return -1
}

/**
 * Reads a list with ",", ";" or a line break between the entries. Some lists carry names such as `Berg, Anna <anna@example.org>` without
 * quotes: a part that is no address belongs to the name after it.
 */
fun parseAddresses(text: String): ParsedAddresses {
    val valid = mutableListOf<MailAddress>()
    val invalid = mutableListOf<String>()
    val nameParts = mutableListOf<Entry>()

    fun giveUpName() {
        invalid += nameParts.map { it.raw }
        nameParts.clear()
    }
    for (entry in entries(text)) {
        if (entry.raw.isEmpty()) continue
        val address = normalAddress(entry.address ?: entry.name)
        if (address == null) {
            nameParts += entry
            // Only a comma can be part of a name.
            if (entry.address != null || entry.quoted || entry.end != ',') giveUpName()
            continue
        }
        if (entry.address == null) {
            giveUpName()
            valid += MailAddress(address)
            continue
        }
        val name = (nameParts.map { it.name } + entry.name).joinToString(", ").onOneLine()
        nameParts.clear()
        valid += MailAddress(address, name.takeUnless { it.isEmpty() || it.equals(entry.address.trim(), ignoreCase = true) })
    }
    giveUpName()
    return ParsedAddresses(valid, invalid)
}

/** Can be read back with [parseAddresses]. */
fun List<MailAddress>.toText(): String = joinToString(", ") {
    val name = it.name?.onOneLine().orEmpty()
    when {
        name.isEmpty() -> it.address
        name.any(SPECIAL::contains) -> "\"${name.replace("\\", "\\\\").replace("\"", "\\\"")}\" <${it.address}>"
        else -> "$name <${it.address}>"
    }
}
