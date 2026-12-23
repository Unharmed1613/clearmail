package eu.clearmail.app.compose

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract.CommonDataKinds.Email
import androidx.core.content.ContextCompat
import eu.clearmail.app.data.KnownAddress
import eu.clearmail.app.data.SuggestionDao
import eu.clearmail.app.mail.MailAddress
import eu.clearmail.app.mail.normalAddress
import eu.clearmail.app.mail.onOneLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val MOST = 8
private const val SHORTEST = 2
private val wordStart = Regex("[\\s\"'(,]+")

class Suggestion(val address: MailAddress, val fromContacts: Boolean)

/** Empty without the permission. */
fun interface ContactSearch {
    suspend fun find(text: String): List<MailAddress>
}

/** One for each message being written: what clearmail knows itself is read once. */
class Suggestions(private val dao: SuggestionDao, private val contacts: ContactSearch) {
    private var writtenTo: List<KnownAddress>? = null
    private var senders: List<KnownAddress>? = null

    /** Those the user has written to come first, then contacts, then senders. [chosen]: addresses in lower case. */
    suspend fun find(text: String, chosen: Set<String>): List<Suggestion> {
        val wanted = text.trim()
        if (wanted.length < SHORTEST) return emptyList()
        val first = (writtenTo ?: dao.writtenTo().also { writtenTo = it }).matching(wanted)
        val fromPhone = contacts.find(wanted).map { Suggestion(it, true) }
        val last = (senders ?: dao.senders().also { senders = it }).matching(wanted)
        return (first + fromPhone + last).distinctBy { it.address.address.lowercase() }
            .filter { it.address.address.lowercase() !in chosen }.take(MOST)
    }

    private suspend fun List<KnownAddress>.matching(wanted: String) = withContext(Dispatchers.Default) {
        filter { known ->
            val name = known.name.orEmpty()
            known.address.startsWith(wanted, ignoreCase = true) || name.startsWith(wanted, ignoreCase = true) ||
                name.split(wordStart).any { it.startsWith(wanted, ignoreCase = true) }
        }.mapNotNull { known -> normalAddress(known.address)?.let { Suggestion(MailAddress(it, known.name), false) } }
    }
}

fun mayReadContacts(context: Context) =
    ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

/** Reads only, and keeps nothing. */
class PhoneContacts(private val context: Context) : ContactSearch {
    override suspend fun find(text: String): List<MailAddress> = withContext(Dispatchers.IO) {
        if (!mayReadContacts(context)) return@withContext emptyList()
        val found = mutableListOf<MailAddress>()
        try {
            context.contentResolver.query(
                Uri.withAppendedPath(Email.CONTENT_FILTER_URI, Uri.encode(text)), arrayOf(Email.ADDRESS, Email.DISPLAY_NAME_PRIMARY), null, null, null,
            )?.use { rows ->
                while (rows.moveToNext() && found.size < MOST) {
                    val address = normalAddress(rows.getString(0).orEmpty()) ?: continue
                    found += MailAddress(address, rows.getString(1)?.onOneLine()?.takeIf { it.isNotEmpty() && it != address })
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyList() // taken away meanwhile
        }
        found
    }
}
