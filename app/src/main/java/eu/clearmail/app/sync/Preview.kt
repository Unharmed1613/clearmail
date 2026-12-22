package eu.clearmail.app.sync

import org.jsoup.Jsoup

private const val PREVIEW_LENGTH = 140
private val whitespace = Regex("\\s+")

/** The first words of a message without quotes, for the list. */
fun previewOf(html: String?, text: String?): String {
    val plain = if (!text.isNullOrBlank()) text else html?.let { Jsoup.parse(it).body().text() }.orEmpty()
    val words = plain.lineSequence().filterNot { it.trimStart().startsWith(">") }.joinToString(" ")
        .replace(whitespace, " ").trim()
    if (words.length <= PREVIEW_LENGTH) return words
    val end = if (words[PREVIEW_LENGTH - 1].isHighSurrogate()) PREVIEW_LENGTH - 1 else PREVIEW_LENGTH
    return words.substring(0, end)
}
