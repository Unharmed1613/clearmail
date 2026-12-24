package eu.clearmail.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.withTransaction

/** Messages that reply to one another. Only within an account. */
@Entity(
    tableName = "conversations",
    foreignKeys = [ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("accountId")],
)
data class ConversationEntity(@PrimaryKey(autoGenerate = true) val id: Long = 0, val accountId: Long)

/** Every Message-ID a conversation knows, also of messages that are not on the phone. */
@Entity(
    tableName = "conversation_refs",
    primaryKeys = ["accountId", "ref"],
    foreignKeys = [ForeignKey(ConversationEntity::class, ["id"], ["conversationId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("conversationId")],
)
data class ConversationRef(val accountId: Long, val ref: String, val conversationId: Long) {
    override fun toString() = "ConversationRef($conversationId)"
}

class UnlinkedMessage(val id: Long, val accountId: Long, val messageIdHeader: String?, val inReplyTo: String?, val referencesHeader: String?)

@Dao
interface ConversationDao {
    /** Null: there is no such message, or it has its conversation already. */
    @Query(
        """SELECT m.id, f.accountId, m.messageIdHeader, m.inReplyTo, m.referencesHeader FROM messages m
           JOIN folders f ON f.id = m.folderId WHERE m.id = :messageId AND m.conversationId IS NULL""",
    )
    suspend fun unlinked(messageId: Long): UnlinkedMessage?

    @Query("SELECT id FROM messages WHERE conversationId IS NULL AND id > :after ORDER BY id LIMIT :limit")
    suspend fun unlinkedAfter(after: Long, limit: Int): List<Long>

    @Query("SELECT DISTINCT conversationId FROM conversation_refs WHERE accountId = :accountId AND ref IN (:refs) ORDER BY conversationId")
    suspend fun conversationsWith(accountId: Long, refs: List<String>): List<Long>

    @Insert
    suspend fun insert(conversation: ConversationEntity): Long

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRefs(refs: List<ConversationRef>)

    @Query("UPDATE messages SET conversationId = :conversationId WHERE id = :messageId")
    suspend fun setConversation(messageId: Long, conversationId: Long)

    @Query("UPDATE messages SET conversationId = :to WHERE conversationId IN (:from)")
    suspend fun moveMessages(from: List<Long>, to: Long)

    @Query("UPDATE conversation_refs SET conversationId = :to WHERE conversationId IN (:from)")
    suspend fun moveRefs(from: List<Long>, to: Long)

    @Query("DELETE FROM conversations WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("DELETE FROM conversations WHERE NOT EXISTS (SELECT 1 FROM messages m WHERE m.conversationId = conversations.id)")
    suspend fun deleteEmpty()
}

private const val MOST_REFERENCES = 50
private const val LONGEST_REFERENCE = 1_000
private const val LINK_BLOCK = 100
private val idInBrackets = Regex("<([^<>\\s]+)>")

/** The messages a message belongs to, its own id first, each once. Without the angle brackets; text beside them is ignored. */
fun referencesOf(messageId: String?, inReplyTo: String?, references: String?): List<String> {
    fun ids(header: String?) = header?.let { idInBrackets.findAll(it).map { id -> id.groupValues[1] }.toList() }.orEmpty()
    val all = ids(references)
    // The first is where the conversation began, the last are the nearest.
    val some = if (all.size > MOST_REFERENCES) all.take(1) + all.takeLast(MOST_REFERENCES - 1) else all
    return (ids(messageId).take(1) + ids(inReplyTo).take(MOST_REFERENCES) + some).filter { it.length <= LONGEST_REFERENCE }.distinct()
}

/** Puts messages into conversations by what their headers refer to, never by subject. */
class ConversationLinks(private val db: MailDb) {
    /** Inside the transaction that stores the messages. */
    suspend fun link(messageIds: List<Long>) = db.withTransaction {
        for (id in messageIds) {
            val message = db.conversations().unlinked(id) ?: continue
            val refs = referencesOf(message.messageIdHeader, message.inReplyTo, message.referencesHeader)
            val known = db.conversations().conversationsWith(message.accountId, refs)
            val conversation = known.firstOrNull() ?: db.conversations().insert(ConversationEntity(accountId = message.accountId))
            val others = known.drop(1)
            if (others.isNotEmpty()) {
                db.conversations().moveMessages(others, conversation)
                db.conversations().moveRefs(others, conversation)
                db.conversations().delete(others)
            }
            db.conversations().insertRefs(refs.map { ConversationRef(message.accountId, it, conversation) })
            db.conversations().setConversation(id, conversation)
        }
    }

    /** The messages from before there were conversations. */
    suspend fun linkStored() {
        var last = 0L
        while (true) {
            val block = db.conversations().unlinkedAfter(last, LINK_BLOCK).ifEmpty { return }
            link(block)
            last = block.last()
        }
    }

    suspend fun removeEmpty() = db.conversations().deleteEmpty()
}
