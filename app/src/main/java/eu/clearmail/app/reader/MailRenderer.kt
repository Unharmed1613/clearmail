package eu.clearmail.app.reader

import app.k9mail.html.cleaner.HtmlHeadProvider
import app.k9mail.html.cleaner.HtmlProcessor
import eu.clearmail.app.data.StoredBody
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

const val LINK_SCHEME = "clearmail-link"

data class MailLink(val href: String, val shownText: String) {
    override fun toString() = "MailLink"
}

/** [links]: index as used in the href "clearmail-link:<index>". */
data class RenderedMail(val html: String, val links: List<MailLink>, val hasRemoteContent: Boolean) {
    override fun toString() = "RenderedMail(${links.size} links)"
}

/** No initial scale, because the view then shrinks a wide mail to the screen. */
private const val STYLE = """<meta name="viewport" content="width=device-width"><style>
body{font-family:sans-serif;font-size:16px;line-height:1.5;margin:16px;overflow-wrap:break-word}
img{max-width:100%;height:auto}
.clearmail-text{white-space:pre-wrap}
</style>"""

private val remoteInCss = Regex("url\\(\\s*['\"]?\\s*https:|@import\\s+['\"]\\s*https:", RegexOption.IGNORE_CASE)
private val addressInText = Regex("https?://[^\\s<>\"]+", RegexOption.IGNORE_CASE)

/** Turns a message into HTML that runs nothing, loads nothing unasked, and opens no link by itself. */
class MailRenderer {
    private val processor = HtmlProcessor(
        emptySet(),
        object : HtmlHeadProvider {
            override val headHtml = STYLE
        },
    )

    fun render(body: StoredBody, remoteContent: Boolean): RenderedMail {
        val given = body.html?.takeIf(String::isNotBlank)?.let(Jsoup::parse)?.takeIf(::showsSomething)
        val source = when {
            given != null -> given.apply { select("base, meta").remove() }.compact()
            !body.text.isNullOrBlank() -> textAsHtml(body.text)
            else -> return RenderedMail("", emptyList(), false)
        }
        val document = Jsoup.parse(processor.processForDisplay(source))
        // First of all, so that nothing before it can start to load.
        document.head().prependElement("meta")
            .attr("http-equiv", "Content-Security-Policy")
            .attr("content", "default-src 'none'; style-src 'unsafe-inline'; img-src cid: data:" + if (remoteContent) " https:" else "")
        val links = numberLinks(document)
        return RenderedMail(document.compact(), links, hasRemoteContent(document))
    }

    private fun Document.compact(): String {
        outputSettings().prettyPrint(false)
        return outerHtml()
    }

    private fun numberLinks(document: Document): List<MailLink> {
        val links = mutableListOf<MailLink>()
        for (element in document.select("a[href], area[href]")) {
            val link = MailLink(element.attr("href"), element.text().ifEmpty { element.attr("alt") })
            if (cleanLink(link.href, link.shownText) == null) {
                element.removeAttr("href")
            } else {
                element.attr("href", "$LINK_SCHEME:${links.size}")
                links += link
            }
        }
        return links
    }

    private fun hasRemoteContent(document: Document): Boolean =
        document.select("img[src], [background]").any { element ->
            listOf("src", "background").any { element.attr(it).trim().startsWith("https:", ignoreCase = true) }
        } || document.select("[style]").any { remoteInCss.containsMatchIn(it.attr("style")) } ||
            document.select("style").any { remoteInCss.containsMatchIn(it.data()) }

    private fun textAsHtml(text: String) = buildString {
        append("<div class=\"clearmail-text\" dir=\"auto\">")
        var end = 0
        for (match in addressInText.findAll(text)) {
            val address = match.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '\'')
            escape(text, end, match.range.first)
            append("<a href=\"").escape(address).append("\">").escape(address).append("</a>")
            end = match.range.first + address.length
        }
        escape(text, end, text.length)
        append("</div>")
    }

    private fun StringBuilder.escape(text: String, start: Int = 0, end: Int = text.length) = apply {
        for (i in start until end) {
            when (val c = text[i]) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                else -> append(c)
            }
        }
    }
}

/** Otherwise the plain text of the message is shown. */
fun showsSomething(document: Document) = document.body().hasText() || document.selectFirst("img, [background]") != null
