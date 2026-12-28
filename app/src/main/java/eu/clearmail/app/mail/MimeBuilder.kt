package eu.clearmail.app.mail

import com.fsck.k9.mail.Address
import com.fsck.k9.mail.Body
import com.fsck.k9.mail.internet.AddressHeaderBuilder
import com.fsck.k9.mail.internet.Headers
import com.fsck.k9.mail.internet.MimeBodyPart
import com.fsck.k9.mail.internet.MimeHeader
import com.fsck.k9.mail.internet.MimeMessage
import com.fsck.k9.mail.internet.MimeMessageHelper
import com.fsck.k9.mail.internet.MimeMultipart
import com.fsck.k9.mail.internet.TextBody
import java.io.File
import java.io.FilterOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Base64
import java.util.Date

/** Longer ones could exceed the line length of mail once they are encoded. */
private const val NAME_LENGTH = 100
private const val FILE_NAME_LENGTH = 200
private const val HEADER_LENGTH = 900
private val lineEnd = Regex("\r\n|\r|\n")
private val simpleType = Regex("[a-z0-9][a-z0-9.+_-]*/[a-z0-9][a-z0-9.+_-]*")
private const val UNKNOWN_TYPE = "application/octet-stream"
const val MAIL_TYPE = "message/rfc822"
private const val LINE_LENGTH = 999 // with the CR

/**
 * Plain text and attachments, nothing else: no header names the app, its version, the time zone or asks for a receipt.
 * The result can be written several times.
 */
internal fun buildMessage(mail: OutgoingMail): MimeMessage {
    val message = BuiltMessage(mail)
    message.addSentDate(Date(mail.date), true)
    message.setFrom(mail.from.toCore())
    message.setAddresses("To", mail.to)
    message.setAddresses("Cc", mail.cc)
    message.setAddresses("Bcc", mail.bcc)
    message.subject = mail.subject.onOneLine()
    message.setHeader("Message-ID", mail.messageId)
    mail.inReplyTo?.onOneLine()?.takeIf { it.length in 1..HEADER_LENGTH }?.let(message::setInReplyTo)
    mail.references?.onOneLine()?.takeIf { it.length in 1..HEADER_LENGTH }?.let { message.setHeader("References", it) }

    val text = TextBody(mail.text.replace(lineEnd, "\r\n"))
    if (mail.files.isEmpty()) {
        MimeMessageHelper.setBody(message, text)
    } else {
        val parts = MimeMultipart.newInstance()
        parts.addBodyPart(MimeBodyPart(text, "text/plain"))
        for (file in mail.files) parts.addBodyPart(file.toPart())
        MimeMessageHelper.setBody(message, parts)
    }
    return message
}

/** The mail core reads the recipients from here, not back from the headers. */
private class BuiltMessage(mail: OutgoingMail) : MimeMessage() {
    init {
        mTo = mail.to.toCore()
        mCc = mail.cc.toCore()
        mBcc = mail.bcc.toCore()
    }

    /** The mail core compares the size with the limit of the server only when this is true. */
    override fun hasAttachments() = true

    fun setAddresses(header: String, addresses: List<MailAddress>) {
        if (addresses.isNotEmpty()) setHeader(header, AddressHeaderBuilder.createHeaderValue(addresses.toCore()))
    }
}

private fun List<MailAddress>.toCore() = Array(size) { this[it].toCore() }

private fun MailAddress.toCore() = Address(address, name?.onOneLine()?.let { shorten(it, NAME_LENGTH) }?.ifEmpty { null }, false)

private fun shorten(text: String, length: Int) = when {
    text.length <= length -> text
    text[length - 1].isHighSurrogate() -> text.substring(0, length - 1)
    else -> text.substring(0, length)
}

private fun OutgoingFile.toPart(): MimeBodyPart {
    val name = shorten(name.onOneLine(), FILE_NAME_LENGTH).ifEmpty { "attachment" }
    // Messages and multiparts must not be encoded in base64. A mail that can go out as it is stays a mail; the others travel as plain files.
    val asMail = mimeType.equals(MAIL_TYPE, ignoreCase = true) && file.isPlainAscii()
    val type = if (asMail) MAIL_TYPE else {
        mimeType.lowercase().takeIf { simpleType.matches(it) && !it.startsWith("message/") && !it.startsWith("multipart/") }
    }
    return MimeBodyPart(if (asMail) UnchangedBody(file) else FileBody(file), Headers.contentType(type ?: UNKNOWN_TYPE, name)).apply {
        setHeader(MimeHeader.HEADER_CONTENT_TRANSFER_ENCODING, if (asMail) "7bit" else "base64")
        setHeader(MimeHeader.HEADER_CONTENT_DISPOSITION, Headers.contentDisposition("attachment", name, file.length()))
    }
}

/** Seven bits, lines that end with CR LF and are not too long: every server takes this without encoding. */
private fun File.isPlainAscii(): Boolean = inputStream().buffered().use { input ->
    var length = 0
    var last = 0
    while (true) {
        val byte = input.read()
        if (byte < 0) break
        if (byte == 0 || byte > 127 || (byte == '\n'.code) != (last == '\r'.code)) return@use false
        length = if (byte == '\n'.code) 0 else length + 1
        if (length > LINE_LENGTH) return@use false
        last = byte
    }
    last != '\r'.code
}

private class UnchangedBody(private val file: File) : Body {
    override fun getInputStream(): InputStream = file.inputStream()

    override fun setEncoding(encoding: String) = require(encoding.equals("7bit", ignoreCase = true))

    override fun writeTo(out: OutputStream) {
        inputStream.use { it.copyTo(out) }
    }
}

/** Reads the file each time it is written and keeps it. */
private class FileBody(private val file: File) : Body {
    override fun getInputStream(): InputStream = file.inputStream()

    override fun setEncoding(encoding: String) = require(encoding.equals("base64", ignoreCase = true))

    override fun writeTo(out: OutputStream) {
        val open = object : FilterOutputStream(out) {
            override fun write(bytes: ByteArray, offset: Int, length: Int) = out.write(bytes, offset, length)
            override fun close() = flush() // the rest of the message follows
        }
        Base64.getMimeEncoder().wrap(open).use { encoded -> inputStream.use { it.copyTo(encoded) } }
    }
}
