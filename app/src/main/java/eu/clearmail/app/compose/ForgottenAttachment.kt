package eu.clearmail.app.compose

import java.text.Normalizer

/** Whole words: neither "Anhänger" nor "unattached". "Anlage" alone is just as often a machine or a garden. */
private val announcing = Regex(
    "(?<![\\p{L}\\p{N}])(?:anhang|anhangs|anhänge|anhängen|anbei|angehängte?[nmrs]?|beigefügte?[nmrs]?|(?:in der|als|siehe) anlage|attached|attachments?|enclosed)(?![\\p{L}\\p{N}])",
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
