package eu.clearmail.app.compose

import eu.clearmail.app.data.MessageEntity
import eu.clearmail.app.data.StoredBody
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.mail.normalAddress
import eu.clearmail.app.mail.onOneLine
import eu.clearmail.app.mail.parseAddresses
import eu.clearmail.app.reader.showsSomething
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

const val QUOTE_LENGTH = 100_000
private const val REFERENCES_LENGTH = 900

class ReplyRecipients(val to: List<MailAddress>, val cc: List<MailAddress>)

private fun String.key() = (normalAddress(this) ?: this).lowercase()
private fun List<MailAddress>.once() = distinctBy { it.address.key() }

/** [own]: the addresses of the account the message lies in. */
fun replyRecipients(message: MessageEntity, all: Boolean, own: Set<String>): ReplyRecipients {
    val mine = own.map { it.key() }.toSet()
    fun List<MailAddress>.others() = filter { it.address.key() !in mine }
    val to = parseAddresses(message.toList).valid
    val cc = parseAddresses(message.ccList).valid
    val from = message.fromAddress?.let(::normalAddress)?.let { MailAddress(it, message.fromName?.onOneLine()?.ifEmpty { null }) }

    val answerTo = parseAddresses(message.replyTo).valid
    // Whoever answers their own message goes on writing to the same people. A form on a website also writes in the name of
    // its owner, but names the customer as the one to answer.
    if (answerTo.others().isEmpty() && from != null && from.address.key() in mine) {
        val first = to.others().ifEmpty { to }.once()
        return ReplyRecipients(first, if (all) cc.others().without(first) else emptyList())
    }
    val first = answerTo.ifEmpty { listOfNotNull(from) }.once()
    return ReplyRecipients(first, if (all) (to + cc).others().without(first) else emptyList())
}

private fun List<MailAddress>.without(others: List<MailAddress>): List<MailAddress> {
    val known = others.map { it.address.key() }.toSet()
    return filter { it.address.key() !in known }.once()
}

/** The own address a message was written to, or was sent from. */
fun answeringAddress(message: MessageEntity, own: List<String>): String? {
    val written = parseAddresses(message.toList).valid + parseAddresses(message.ccList).valid
    val candidates = written.map { it.address.key() } + listOfNotNull(message.fromAddress?.key())
    return candidates.firstNotNullOfOrNull { address -> own.find { it.key() == address } }
}

private val replyMark = Regex("^(re|aw|antw)\\s*(\\[\\d+])?\\s*:", RegexOption.IGNORE_CASE)
private val forwardMark = Regex("^(fwd|fw|wg)\\s*:", RegexOption.IGNORE_CASE)

fun replySubject(subject: String?): String = marked(subject, "Re: ", replyMark)

fun forwardSubject(subject: String?): String = marked(subject, "Fwd: ", forwardMark)

/** A reply or a forwarded message: its subject comes from someone else. */
fun isAnswer(subject: String) = subject.trim().let { replyMark.containsMatchIn(it) || forwardMark.containsMatchIn(it) }

private fun marked(subject: String?, mark: String, known: Regex): String {
    val clean = subject.orEmpty().onOneLine()
    return if (known.containsMatchIn(clean)) clean else mark + clean
}

/** The text of a message, else its HTML as text with its line breaks. */
fun plainText(body: StoredBody): String {
    val text = body.text?.takeIf(String::isNotBlank) ?: body.html?.let { htmlToText(Jsoup.parse(it)) }.orEmpty()
    return text.withOwnBreaks()
}

private fun String.withOwnBreaks() = replace("\r\n", "\n").replace('\r', '\n').trim('\n')

/**
 * The text the reader shows. The plain text beside the HTML can say something else, and HTML can hide text: only the
 * sender would know that it goes along. Rules in a style sheet are not followed.
 */
fun shownText(body: StoredBody): String {
    val html = body.html?.takeIf(String::isNotBlank)?.let(Jsoup::parse)?.takeIf(::showsSomething)
        ?: return body.text.orEmpty().withOwnBreaks()
    html.body().allElements.filter(::isHidden).forEach { it.remove() }
    return htmlToText(html).withOwnBreaks()
}

private val hiding = Regex("(^|;)(display:none|visibility:hidden|(opacity|font-size):(0+(\\.0*)?|\\.0+)(?![\\d.]))")

private fun isHidden(element: Element) =
    element.hasAttr("hidden") || hiding.containsMatchIn(element.attr("style").replace(spaces, "").lowercase())

private val paragraphs = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "blockquote", "ul", "ol", "table", "pre")
private val cells = setOf("td", "th")
private val unseen = setOf("style", "script", "head", "title", "template", "noscript")
private val spaces = Regex("[\\s\\u00A0]+")

private fun htmlToText(html: Document): String {
    val out = StringBuilder()
    var breaks = 0 // line breaks due before the next word
    var space = false
    var hidden = 0
    var pre = 0

    fun breakLine(count: Int) {
        if (out.isNotEmpty()) breaks = maxOf(breaks, count)
        space = false
    }
    fun word(text: String) {
        repeat(breaks) { out.append('\n') }
        if (space && breaks == 0 && out.isNotEmpty() && out.last() != '\n') out.append(' ')
        breaks = 0
        space = false
        out.append(text)
    }
    html.body().traverse(object : NodeVisitor {
        override fun head(node: Node, depth: Int) {
            if (node is Element) {
                val name = node.normalName()
                if (name in unseen) hidden++
                if (name == "pre") pre++
                if (hidden > 0) return
                when {
                    name == "br" -> { breaks++; space = false }
                    name in paragraphs -> breakLine(2)
                    name in cells -> space = true
                    node.isBlock -> breakLine(1)
                }
            } else if (node is TextNode && hidden == 0) {
                val text = node.wholeText
                if (pre > 0) return word(text.trimEnd('\n'))
                val clean = text.replace(spaces, " ")
                if (clean.startsWith(' ')) space = true
                if (clean.isBlank()) return
                word(clean.trim())
                space = clean.endsWith(' ')
            }
        }

        override fun tail(node: Node, depth: Int) {
            if (node !is Element) return
            val name = node.normalName()
            if (hidden == 0) {
                if (name in paragraphs) breakLine(2) else if (name != "br" && name !in cells && node.isBlock) breakLine(1)
            }
            if (name in unseen) hidden--
            if (name == "pre") pre--
        }
    })
    return out.toString()
}

/** Cuts [text] to [length] characters. Null: it is short enough. */
fun shortened(text: String, length: Int): String? {
    if (text.length <= length) return null
    return text.substring(0, if (text[length - 1].isHighSurrogate()) length - 1 else length)
}

fun quote(intro: String, text: String): String {
    val short = shortened(text, QUOTE_LENGTH)
    val lines = (short ?: text).lines() + listOfNotNull("[…]".takeIf { short != null })
    return lines.joinToString("\n", "$intro\n") { if (it.startsWith('>')) ">$it" else "> $it" }
}

private val messageId = Regex("<[^<>\\s]+>")

/** For the header "References": what the message refers to and itself. The first and the nearest ones count most. */
fun replyReferences(message: MessageEntity): String? {
    val own = message.messageIdHeader?.let { messageId.find(it)?.value } ?: return null
    val before = (message.referencesHeader ?: message.inReplyTo).orEmpty()
    val ids = messageId.findAll(before).map { it.value }.filter { it != own }.distinct().toList() + own
    val nearest = ArrayDeque(ids.drop(1))
    var length = ids.sumOf { it.length + 1 }
    while (length > REFERENCES_LENGTH && nearest.size > 1) length -= nearest.removeFirst().length + 1
    if (length > REFERENCES_LENGTH) return own.takeIf { it.length <= REFERENCES_LENGTH }
    return (ids.take(1) + nearest).joinToString(" ")
}
