package eu.clearmail.app.reader

import eu.clearmail.app.data.StoredBody

/** Longer messages can make the phone slow or the view for HTML crash. */
const val HTML_LENGTH = 1_000_000

/** How an open message is shown. */
sealed interface Showing {
    class Html(val mail: RenderedMail) : Showing

    /** Only its text. [canTryOriginal]: the user may ask for the HTML all the same. */
    class Plain(val canTryOriginal: Boolean) : Showing
}

/** [original]: the user wants to see the HTML however long it is. */
fun showing(body: StoredBody, original: Boolean, render: () -> RenderedMail): Showing {
    val html = body.html?.takeIf(String::isNotBlank)
    if (html == null && (body.text?.length ?: 0) > HTML_LENGTH) return Showing.Plain(canTryOriginal = false)
    if (html != null && html.length > HTML_LENGTH && !original) return Showing.Plain(canTryOriginal = true)
    return try {
        Showing.Html(render())
    } catch (_: RuntimeException) {
        Showing.Plain(canTryOriginal = false)
    } catch (_: StackOverflowError) {
        Showing.Plain(canTryOriginal = false)
    } catch (_: OutOfMemoryError) {
        Showing.Plain(canTryOriginal = false)
    }
}
