package eu.clearmail.app.compose

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.IntentCompat
import eu.clearmail.app.mail.onOneLine
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What another app or a link wants to have in a new message. */
class SharedContent(
    val to: String = "",
    val cc: String = "",
    val bcc: String = "",
    val subject: String = "",
    val text: String = "",
    val files: List<Uri> = emptyList(),
) {
    override fun toString() = "SharedContent"
}

/** Only recipients, subject and text. A link cannot attach a file. Null: this is no such link. */
fun parseMailto(uri: String): SharedContent? {
    if (!uri.startsWith("mailto:", ignoreCase = true)) return null
    val rest = uri.substring("mailto:".length).substringBefore('#')
    val fields = rest.substringAfter('?', "").split('&').filter { '=' in it }
        .map { decode(it.substringBefore('=')).lowercase() to decode(it.substringAfter('=')) }
    fun all(name: String) = fields.filter { it.first == name }.map { it.second.onOneLine() }
    return SharedContent(
        to = (listOf(decode(rest.substringBefore('?')).onOneLine()) + all("to")).filter(String::isNotEmpty).joinToString(", "),
        cc = all("cc").joinToString(", "),
        bcc = all("bcc").joinToString(", "),
        subject = all("subject").firstOrNull().orEmpty(),
        text = fields.filter { it.first == "body" }.joinToString("\n") { it.second }.replace("\r\n", "\n").replace('\r', '\n'),
    )
}

/** Unlike in web forms a "+" is a "+". What is no valid code stays as it is. */
private fun decode(text: String): String {
    if ('%' !in text) return text
    val bytes = ByteArrayOutputStream()
    var i = 0
    while (i < text.length) {
        val code = if (text[i] == '%' && i + 2 < text.length) hex(text[i + 1]) * 16 + hex(text[i + 2]) else -1
        if (code >= 0) {
            bytes.write(code)
            i += 3
        } else {
            val end = text.indexOf('%', i + 1).let { if (it < 0) text.length else it }
            bytes.write(text.substring(i, end).toByteArray())
            i = end
        }
    }
    return bytes.toByteArray().decodeToString()
}

/** So low for other characters that the whole code is below zero. */
private fun hex(c: Char) = if (c in '0'..'9' || c in 'a'..'f' || c in 'A'..'F') c.digitToInt(16) else -1000

/** [ownAuthority]: where clearmail offers its own files, which nobody may attach this way. Null: nothing to write. */
fun sharedContent(intent: Intent, ownAuthority: String): SharedContent? = try {
    when (intent.action) {
        Intent.ACTION_SEND, Intent.ACTION_SEND_MULTIPLE -> fromExtras(intent)
        Intent.ACTION_SENDTO, Intent.ACTION_VIEW -> parseMailto(intent.dataString.orEmpty())?.let { link ->
            val extras = fromExtras(intent)
            SharedContent(link.to, link.cc, link.bcc, link.subject.ifEmpty { extras.subject }, link.text.ifEmpty { extras.text })
        }
        else -> null
    }?.let { SharedContent(it.to, it.cc, it.bcc, it.subject, it.text, it.files.filter { file -> mayAttach(file, ownAuthority) }) }
} catch (_: RuntimeException) {
    null // other apps can put anything into an intent
}

/** Files are only taken through a provider: a path could lead to the data of clearmail itself. */
fun mayAttach(file: Uri, ownAuthority: String) =
    file.scheme == ContentResolver.SCHEME_CONTENT && file.authority?.substringAfterLast('@').let { it != null && !it.equals(ownAuthority, ignoreCase = true) }

/** How many files another app wanted to attach, whether allowed or not. */
fun sharedFileCount(intent: Intent) = try {
    streams(intent).size
} catch (_: RuntimeException) {
    0
}

private fun streams(intent: Intent): List<Uri> = when (intent.action) {
    Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
    Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty().filterNotNull()
    else -> emptyList()
}

private fun fromExtras(intent: Intent): SharedContent {
    fun addresses(key: String) = intent.getStringArrayExtra(key).orEmpty().filterNotNull().joinToString(", ") { it.onOneLine() }
    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)
        ?: intent.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)?.filterNotNull()?.joinToString("\n")
    return SharedContent(
        to = addresses(Intent.EXTRA_EMAIL), cc = addresses(Intent.EXTRA_CC), bcc = addresses(Intent.EXTRA_BCC),
        subject = intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()?.onOneLine().orEmpty(),
        text = text?.toString().orEmpty(), files = streams(intent),
    )
}

/** Copies the files at once, because the permission to read them ends with the window. Returns how many failed. */
suspend fun DraftMaker.attachFiles(id: Long, files: List<Uri>, resolver: ContentResolver, ownAuthority: String): Int = files.count { file ->
    if (!mayAttach(file, ownAuthority)) return@count true
    val (name, type) = withContext(Dispatchers.IO) {
        try {
            val name = resolver.query(file, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
            }
            name to resolver.getType(file)
        } catch (_: RuntimeException) {
            null to null // the provider of another app may fail in any way
        }
    }
    !attach(id, name ?: file.lastPathSegment.orEmpty(), type ?: "application/octet-stream") {
        try {
            resolver.openInputStream(file)
        } catch (e: RuntimeException) {
            throw java.io.IOException(e)
        }
    }
}
