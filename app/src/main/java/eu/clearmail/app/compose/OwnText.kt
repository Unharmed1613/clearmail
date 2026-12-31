package eu.clearmail.app.compose

/**
 * Where the user's own words stand in the [text] of a draft: above the signature, the quote and a forwarded message, without the space
 * around them. Null: there are none. [forwardTitle]: the line that starts a forwarded message, R.string.forward_title.
 */
fun ownText(text: String, signature: String, forwardTitle: String): IntRange? {
    var end = text.length
    var at = 0
    var before = 0 // where the line before starts, if it can be the heading of a quote
    var heading = false
    for (line in text.lineSequence()) {
        val signed = signature.isNotEmpty() && line == "-- " && text.startsWith(signature, at + line.length + 1) &&
            text.getOrNull(at + line.length + 1 + signature.length).let { it == null || it == '\n' }
        if (signed || line.trim() == forwardTitle || line.startsWith('>')) {
            end = if (heading && line.startsWith('>')) before else at
            break
        }
        before = at
        heading = line.trimEnd().lastOrNull().let { it == ':' || it == '：' } // Chinese has a colon of its own
        at += line.length + 1
    }
    val first = (0 until end).firstOrNull { !text[it].isWhitespace() } ?: return null
    return first..(end - 1 downTo first).first { !text[it].isWhitespace() }
}
