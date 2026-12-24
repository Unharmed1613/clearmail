package eu.clearmail.app.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** [WAITING]: not shown yet. [SHOWN]: the notification is there. [DONE]: read, moved, swiped away or seen in the app. */
enum class AnnouncementState { WAITING, SHOWN, DONE }

/**
 * A new message the user is told about, once. The row stays when its message goes: the same message can come back with another id,
 * for example out of the archive, and must not be announced again. So there is no foreign key to it.
 */
@Entity(
    tableName = "announcements",
    foreignKeys = [ForeignKey(AccountEntity::class, ["id"], ["accountId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("accountId", "messageKey", unique = true), Index("messageId")],
)
data class AnnouncementEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val accountId: Long,
    val messageKey: String,
    val messageId: Long,
    val state: AnnouncementState = AnnouncementState.WAITING,
    val at: Long,
) {
    override fun toString() = "AnnouncementEntity($id)"
}

data class OpenAnnouncement(
    val messageId: Long,
    val accountId: Long,
    val state: AnnouncementState,
    val fromName: String?,
    val fromAddress: String?,
    val subject: String?,
    val preview: String?,
    val receivedAt: Long,
) {
    override fun toString() = "OpenAnnouncement($messageId)"
}

/** Still unread and shown in an inbox. */
private const val STILL_NEW = "f.kind = 'INBOX' AND m.seen = 0"

@Dao
interface AnnouncementDao {
    /** What is there already stays as it is. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(rows: List<AnnouncementEntity>)

    /** Newest first. */
    @Query(
        """SELECT a.messageId, a.accountId, a.state, m.fromName, m.fromAddress, m.subject, m.preview, m.receivedAt
           FROM $SHOWN_MESSAGES JOIN announcements a ON a.messageId = m.id WHERE $STILL_NEW AND a.state != 'DONE' ORDER BY m.receivedAt DESC, m.uid DESC""",
    )
    fun open(): Flow<List<OpenAnnouncement>>

    /** Ends all that [open] does not list. */
    @Query("UPDATE announcements SET state = 'DONE' WHERE state != 'DONE' AND messageId NOT IN (SELECT m.id FROM $SHOWN_MESSAGES WHERE $STILL_NEW)")
    suspend fun settle()

    @Query("UPDATE announcements SET state = 'SHOWN' WHERE state = 'WAITING' AND messageId IN (:messageIds)")
    suspend fun setShown(messageIds: List<Long>)

    @Query("UPDATE announcements SET state = 'DONE' WHERE messageId IN (:messageIds)")
    suspend fun setDone(messageIds: List<Long>)

    @Query("UPDATE announcements SET state = 'DONE' WHERE accountId = :accountId AND state != 'DONE'")
    suspend fun accountDone(accountId: Long)

    @Query("UPDATE announcements SET state = 'DONE' WHERE state != 'DONE'")
    suspend fun allDone()

    @Query("DELETE FROM announcements WHERE state = 'DONE' AND at < :time")
    suspend fun deleteDoneBefore(time: Long)
}
