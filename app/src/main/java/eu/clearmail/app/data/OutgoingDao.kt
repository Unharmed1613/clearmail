package eu.clearmail.app.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

private const val OUTGOING_ROW = """SELECT o.id, o.accountId, o.state, o.toList, o.subject, substr(o.text, 1, 300) AS preview, o.changedAt,
    o.sendAt, o.problem, o.serverText, o.draftFolderId, o.draftUid,
    EXISTS (SELECT 1 FROM outgoing_attachments a WHERE a.outgoingId = o.id) AS hasAttachments FROM outgoing o"""

/** The functions that name states change only rows in these states and return how many. So each step happens once. */
@Dao
interface OutgoingDao {
    @Insert
    suspend fun insert(row: OutgoingEntity): Long

    @Query("SELECT * FROM outgoing WHERE id = :id")
    suspend fun get(id: Long): OutgoingEntity?

    @Query("SELECT id FROM outgoing")
    suspend fun allIds(): List<Long>

    @Query("SELECT id FROM outgoing WHERE accountId = :accountId")
    suspend fun idsOfAccount(accountId: Long): List<Long>

    @Query("SELECT * FROM outgoing WHERE accountId = :accountId AND state = :state ORDER BY id")
    suspend fun inState(accountId: Long, state: OutgoingState): List<OutgoingEntity>

    /** The outbox: all but drafts. */
    @Query("$OUTGOING_ROW WHERE o.state != 'DRAFT' ORDER BY o.changedAt DESC, o.id DESC")
    fun waiting(): Flow<List<OutgoingRow>>

    @Query("$OUTGOING_ROW WHERE o.state = 'DRAFT' AND o.accountId = :accountId ORDER BY o.changedAt DESC, o.id DESC")
    fun drafts(accountId: Long): Flow<List<OutgoingRow>>

    @Query("$OUTGOING_ROW WHERE o.state = 'DRAFT' ORDER BY o.changedAt DESC, o.id DESC")
    fun allDrafts(): Flow<List<OutgoingRow>>

    /** What the user has written. DRAFT only. */
    @Query(
        """UPDATE outgoing SET toList = :to, ccList = :cc, bccList = :bcc, subject = :subject, text = :text, changedAt = :now,
           uploaded = 0 WHERE id = :id AND state = 'DRAFT'""",
    )
    suspend fun write(id: Long, to: String, cc: String, bcc: String, subject: String, text: String, now: Long): Int

    /** DRAFT only. */
    @Query("UPDATE outgoing SET accountId = :accountId, identityId = :identityId, text = :text, changedAt = :now, uploaded = 0 WHERE id = :id AND state = 'DRAFT'")
    suspend fun setSender(id: Long, accountId: Long, identityId: Long, text: String, now: Long): Int

    /** DRAFT only. */
    @Query("UPDATE outgoing SET uploaded = 0, changedAt = :now WHERE id = :id AND state = 'DRAFT'")
    suspend fun setChanged(id: Long, now: Long): Int

    /** DRAFT -> WAITING */
    @Query(
        """UPDATE outgoing SET state = 'WAITING', messageIdHeader = :messageId, sentAt = :now, sendAt = :sendAt, changedAt = :now,
           problem = NULL, serverText = NULL, draftFolderId = NULL, draftUid = NULL, draftValidity = NULL, uploaded = 0
           WHERE id = :id AND state = 'DRAFT'""",
    )
    suspend fun submit(id: Long, messageId: String, now: Long, sendAt: Long): Int

    /** WAITING and due -> SENDING */
    @Query("UPDATE outgoing SET state = 'SENDING' WHERE id = :id AND state = 'WAITING' AND (sendAt IS NULL OR sendAt <= :now)")
    suspend fun claim(id: Long, now: Long): Int

    /** WAITING, FAILED -> DRAFT */
    @Query(
        """UPDATE outgoing SET state = 'DRAFT', messageIdHeader = NULL, sentAt = NULL, sendAt = NULL, problem = NULL,
           serverText = NULL, uploaded = 0 WHERE id = :id AND state IN ('WAITING', 'FAILED')""",
    )
    suspend fun takeBack(id: Long): Int

    /** SENDING -> the result */
    @Query("UPDATE outgoing SET state = :state, problem = :problem, serverText = :serverText WHERE id = :id AND state = 'SENDING'")
    suspend fun finish(id: Long, state: OutgoingState, problem: SendProblem?, serverText: String?): Int

    /** FAILED -> WAITING */
    @Query("UPDATE outgoing SET state = 'WAITING', problem = NULL, serverText = NULL, sendAt = :now WHERE id = :id AND state = 'FAILED'")
    suspend fun retry(id: Long, now: Long): Int

    /** UNCLEAR -> WAITING or FILING */
    @Query("UPDATE outgoing SET state = :state, problem = NULL, sendAt = :now WHERE id = :id AND state = 'UNCLEAR'")
    suspend fun resolve(id: Long, state: OutgoingState, now: Long): Int

    /** SENDING -> UNCLEAR, for what was under way when Android ended the app. */
    @Query("UPDATE outgoing SET state = 'UNCLEAR' WHERE state = 'SENDING'")
    suspend fun interrupted(): Int

    /** FAILED because of the password -> WAITING */
    @Query("UPDATE outgoing SET state = 'WAITING', problem = NULL, serverText = NULL WHERE accountId = :accountId AND state = 'FAILED' AND problem = 'SIGN_IN'")
    suspend fun passwordChanged(accountId: Long): Int

    @Query("SELECT id FROM outgoing WHERE state = 'WAITING' AND (sendAt IS NULL OR sendAt <= :now) ORDER BY id")
    suspend fun due(now: Long): List<Long>

    @Query("SELECT MIN(COALESCE(sendAt, 0)) FROM outgoing WHERE state = 'WAITING'")
    suspend fun nextSendAt(): Long?

    @Query("SELECT DISTINCT accountId FROM outgoing WHERE state IN (:states)")
    suspend fun accountsWith(states: List<OutgoingState>): List<Long>

    @Query("SELECT * FROM outgoing WHERE state = 'DRAFT' AND draftFolderId = :folderId AND draftUid = :uid")
    suspend fun draftOf(folderId: Long, uid: Long): OutgoingEntity?

    /** Notes where the version of [changedAt] lies. What was written since then still has to be uploaded. DRAFT only. */
    @Query(
        """UPDATE outgoing SET draftFolderId = :folderId, draftUid = :uid, draftValidity = :validity, uploaded = (changedAt = :changedAt)
           WHERE id = :id AND state = 'DRAFT'""",
    )
    suspend fun setUploaded(id: Long, folderId: Long, uid: Long?, validity: Long?, changedAt: Long): Int

    @Query("UPDATE outgoing SET draftFolderId = NULL, draftUid = NULL, draftValidity = NULL, uploaded = 0 WHERE id = :id")
    suspend fun forgetUpload(id: Long)

    @Query("DELETE FROM outgoing WHERE id = :id")
    suspend fun delete(id: Long)

    @Insert
    suspend fun insertAttachment(attachment: OutgoingAttachmentEntity): Long

    @Query("SELECT * FROM outgoing_attachments WHERE outgoingId = :outgoingId ORDER BY id")
    suspend fun attachments(outgoingId: Long): List<OutgoingAttachmentEntity>

    @Query("SELECT * FROM outgoing_attachments WHERE outgoingId = :outgoingId ORDER BY id")
    fun observeAttachments(outgoingId: Long): Flow<List<OutgoingAttachmentEntity>>

    @Query("UPDATE outgoing_attachments SET ready = 1, size = :size WHERE id = :id")
    suspend fun setReady(id: Long, size: Long): Int

    @Query("DELETE FROM outgoing_attachments WHERE id = :id")
    suspend fun deleteAttachment(id: Long)

    @Insert
    suspend fun insertStale(draft: StaleDraft)

    @Query("SELECT s.* FROM stale_drafts s JOIN folders f ON f.id = s.folderId WHERE f.accountId = :accountId ORDER BY s.id")
    suspend fun staleOfAccount(accountId: Long): List<StaleDraft>

    @Query("SELECT uid FROM stale_drafts WHERE folderId = :folderId")
    suspend fun staleUids(folderId: Long): List<Long>

    @Query("DELETE FROM stale_drafts WHERE id IN (:ids)")
    suspend fun deleteStale(ids: List<Long>)

    /** The version on the server, if there is one, is no longer needed. */
    @Transaction
    suspend fun makeStale(id: Long) {
        val row = get(id) ?: return
        if (row.draftFolderId != null && row.draftUid != null) {
            insertStale(StaleDraft(folderId = row.draftFolderId, uid = row.draftUid, uidValidity = row.draftValidity))
        }
        forgetUpload(id)
    }
}

@Dao
interface IdentityDao {
    @Insert
    suspend fun insert(identity: IdentityEntity): Long

    @Update
    suspend fun update(identity: IdentityEntity)

    @Query("SELECT * FROM identities WHERE id = :id")
    suspend fun get(id: Long): IdentityEntity?

    /** The default comes first. */
    @Query("SELECT * FROM identities WHERE accountId = :accountId ORDER BY position, id")
    suspend fun ofAccount(accountId: Long): List<IdentityEntity>

    @Query("SELECT i.* FROM identities i JOIN accounts a ON a.id = i.accountId ORDER BY a.position, a.id, i.position, i.id")
    fun observeAll(): Flow<List<IdentityEntity>>

    @Query("DELETE FROM identities WHERE id = :id")
    suspend fun delete(id: Long)
}

@Dao
interface CorrespondentDao {
    @Query("SELECT * FROM correspondents WHERE accountId = :accountId AND address = :address")
    suspend fun get(accountId: Long, address: String): Correspondent?

    @Insert(onConflict = androidx.room.OnConflictStrategy.REPLACE)
    suspend fun put(correspondent: Correspondent)

    /** Counts a message to [address]. */
    @Transaction
    suspend fun written(accountId: Long, address: String, name: String?, at: Long) {
        val known = get(accountId, address)
        put(Correspondent(accountId, known?.address ?: address, name ?: known?.name, (known?.count ?: 0) + 1, maxOf(at, known?.lastAt ?: 0)))
    }
}
