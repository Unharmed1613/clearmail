package eu.clearmail.app.compose

import java.text.Normalizer

/** Neither "Anhänger" nor "unattached". "Anlage" alone is just as often a machine or a garden. */
private const val GERMAN_AND_ENGLISH =
    "anhang|anhangs|anhänge|anhängen|anbei|angehängte?[nmrs]?|beigefügte?[nmrs]?|(?:in der|als|siehe) anlage|attached|attachments?|enclosed"

/** Whole words, so nothing that belongs to a word stands beside them. */
private const val IN_WORDS = "[\\p{L}\\p{M}\\p{N}]"

private val announcing = Regex(
    "(?<!$IN_WORDS)(?:$GERMAN_AND_ENGLISH|${attachmentWords.joinToString("|") { it.replace(" ", "\\s+") }})(?!$IN_WORDS)|" +
        attachmentWordsChinese.joinToString("|"),
    RegexOption.IGNORE_CASE,
)

/**
 * Whether the user speaks of a file they send along. Quotes, the signature and a forwarded message are the words of others.
 * [forwardTitle]: the line that starts a forwarded message, R.string.forward_title.
 */
fun announcesAttachment(subject: String, text: String, signature: String, forwardTitle: String): Boolean {
    val written = (if (signature.isEmpty()) text else text.replace("-- \n$signature", "")).lineSequence()
        .takeWhile { it.trim() != forwardTitle }.filterNot { it.trimStart().startsWith('>') }.joinToString("\n")
    val own = if (isAnswer(subject)) written else "$subject\n$written"
    return announcing.containsMatchIn(Normalizer.normalize(own, Normalizer.Form.NFC))
}
