package eu.clearmail.app.reader

import org.jsoup.Jsoup

/** The page for the printer: the lines about the message above its text. */
fun printPage(mail: RenderedMail, lines: List<String>): String {
    val document = Jsoup.parse(mail.html)
    val head = document.body().prependElement("div").attr("style", "border-bottom:1px solid #888;margin-bottom:16px;padding-bottom:8px")
    for (line in lines) head.appendElement("div").text(line)
    document.outputSettings().prettyPrint(false)
    return document.outerHtml()
}
