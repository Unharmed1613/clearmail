package eu.clearmail.app.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import java.text.Normalizer
import java.util.Locale
import kotlinx.coroutines.flow.Flow

/** The words of a message for the search on the phone. [id] is that of the message. */
@Fts4(tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "message_text")
data class MessageText(
    @PrimaryKey @ColumnInfo(name = "rowid") val id: Long,
    val subject: String,
    val people: String,
    val body: String,
) {
    override fun toString() = "MessageText($id)"
}

private const val INDEXED_TEXT = 20_000

/** [plain]: the text of the message, empty while it is not loaded. */
fun MessageEntity.toText(plain: String) = MessageText(
    id, spaced(subject.orEmpty()), spaced(listOfNotNull(fromName, fromAddress, toList, ccList, bccList).joinToString(" ")),
    spaced(plain.take(INDEXED_TEXT)),
)

private const val WITHOUT_SPACES = "[\\p{IsHan}\\p{IsHiragana}\\p{IsKatakana}]"
private val besideSuchLetters = Regex("(?<=$WITHOUT_SPACES)(?=[\\p{L}\\p{N}])|(?<=[\\p{L}\\p{N}])(?=$WITHOUT_SPACES)")

/** Chinese and Japanese are written without spaces. Each letter becomes a word, or only the beginning of a sentence would be found. */
private fun spaced(text: String) = text.replace(besideSuchLetters, " ")

/** [folderName]: as the server names it. */
class SearchRow(@Embedded val message: MessageRow, val folderKind: FolderKind, val folderName: String)

@Dao
interface SearchDao {
    /** [query] is made by [ftsQuery]. Newest first, without drafts: they lie open in their folder. */
    @Query(
        """SELECT $MESSAGE_COLUMNS, f.kind AS folderKind, f.name AS folderName FROM $SHOWN_MESSAGES
           WHERE m.id IN (SELECT rowid FROM message_text WHERE message_text MATCH :query) AND f.kind <> 'DRAFTS'
           ORDER BY m.receivedAt DESC, m.id DESC LIMIT :limit""",
    )
    fun search(query: String, limit: Int): Flow<List<SearchRow>>

    /** At most 500 ids. */
    @Query("SELECT $MESSAGE_COLUMNS, f.kind AS folderKind, f.name AS folderName FROM $SHOWN_MESSAGES WHERE m.id IN (:ids) ORDER BY m.receivedAt DESC, m.id DESC")
    fun rows(ids: List<Long>): Flow<List<SearchRow>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun put(texts: List<MessageText>)

    /** At most 500 ids. */
    @Query("DELETE FROM message_text WHERE rowid IN (:ids)")
    suspend fun delete(ids: List<Long>)

    /** Messages that are not in the index. */
    @Query("SELECT id FROM messages m WHERE id > :after AND NOT EXISTS (SELECT 1 FROM message_text WHERE rowid = m.id) ORDER BY id LIMIT :limit")
    suspend fun missingAfter(after: Long, limit: Int): List<Long>

    @Query("SELECT COUNT(*) FROM message_text WHERE rowid = :id")
    suspend fun has(id: Long): Boolean

    @Query("SELECT rowid FROM message_text WHERE NOT EXISTS (SELECT 1 FROM messages m WHERE m.id = message_text.rowid)")
    suspend fun strays(): List<Long>

    @Query("SELECT COUNT(*) FROM message_text")
    suspend fun count(): Int
}

private const val MOST_WORDS = 5
private const val LONGEST_WORD = 100
private val betweenWords = Regex("[\\s\\p{Z}\\p{Cc}]+")

/** Letters, digits and the marks that belong to letters. */
private const val IN_WORDS = "\\p{L}\\p{M}\\p{N}"
private val aroundWords = Regex("^[^$IN_WORDS]+|[^$IN_WORDS]+$")

/** What the user is looking for, for the search on a server. Quotation marks and commas around a word are not part of it. */
fun searchWords(text: String): List<String> = Normalizer.normalize(text, Normalizer.Form.NFC).split(betweenWords)
    .map { it.replace(aroundWords, "") }.filter(String::isNotEmpty).take(MOST_WORDS)
    .map { word -> word.take(LONGEST_WORD).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it } }.filter(String::isNotEmpty)

private val betweenIndexed = Regex("[^$IN_WORDS]+")
private val endsIndexed = Regex("[^\\p{L}\\p{N}]+")

/**
 * The same for the index on the phone, where each word counts by its beginning. What the index takes apart, at the marks of Hindi or between
 * Chinese letters, is sought in a row. Null: there is nothing to search for.
 */
fun ftsQuery(text: String): String? {
    // Only letters and digits are left, in lower case: so nothing in it can be a sign of the query language.
    val words = searchWords(text).flatMap { it.split(betweenIndexed) }
        .map { word -> spaced(word).split(endsIndexed).filter(String::isNotEmpty) }.filter { it.isNotEmpty() }
    return words.joinToString(" ") { parts ->
        val sought = parts.joinToString(" ").lowercase(Locale.ROOT)
        if (parts.size == 1) "$sought*" else "\"$sought*\""
    }.ifEmpty { null }
}
