package eu.clearmail.app.sync

import androidx.room.withTransaction
import eu.clearmail.app.data.FolderEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.OutgoingEntity
import eu.clearmail.app.data.OutgoingFiles
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.StaleDraft
import eu.clearmail.app.mail.FolderWindow
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MailServer
import eu.clearmail.app.mail.newMessageId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** Keeps the drafts of the phone and those on the server the same. What was changed here always wins. */
class Drafts(private val db: MailDb, private val files: OutgoingFiles, private val engine: SyncEngine) {
    private val dao = db.outgoing()
    /** How many windows show a draft. */
    private val open = ConcurrentHashMap<Long, Int>()

    init {
        engine.whileConnected = ::upload
    }

    /** While a draft is open it stays as it is and is not uploaded. */
    fun opened(id: Long) {
        open.merge(id, 1, Int::plus)
    }

    /** Takes the draft to the server. One that was never touched is deleted instead. */
    suspend fun closed(id: Long, changed: Boolean) {
        open.computeIfPresent(id) { _, count -> (count - 1).takeIf { it > 0 } }
        if (open.containsKey(id)) return
        val row = dao.get(id)?.takeIf { it.state == OutgoingState.DRAFT } ?: return
        if (row.changedAt == 0L && !changed) return remove(row)
        if (!row.uploaded) engine.onServer(row.accountId) { upload(it, row.accountId) }
    }

    /** Here and on the server. */
    suspend fun discard(id: Long) {
        open.remove(id)
        val row = dao.get(id)?.takeIf { it.state == OutgoingState.DRAFT } ?: return
        remove(row)
        if (row.draftUid == null && row.messageIdHeader == null) return
        engine.onServer(row.accountId) { server ->
            val folder = db.folders().ofAccount(row.accountId).find { it.kind == FolderKind.DRAFTS }
            if (folder != null) findLost(server, folder, folder.uidValidity, row)
            upload(server, row.accountId)
        }
    }

    private suspend fun remove(row: OutgoingEntity) = withContext(NonCancellable) {
        db.withTransaction {
            dao.makeStale(row.id)
            dao.delete(row.id)
        }
        withContext(Dispatchers.IO) { files.delete(row.id) }
    }

    /** Uploads what has changed, deletes here what was deleted elsewhere, and there what is stale. */
    suspend fun upload(server: MailServer, accountId: Long) {
        deleteStale(server, accountId)
        val folder = db.folders().ofAccount(accountId).find { it.kind == FolderKind.DRAFTS } ?: return
        val drafts = dao.inState(accountId, OutgoingState.DRAFT).filter { !open.containsKey(it.id) && it.changedAt != 0L }
        if (drafts.isEmpty()) return
        val window = server.window(folder.serverId, folder.messageLimit)
        for (draft in drafts) {
            try {
                if (draft.uploaded && draft.draftFolderId != null) {
                    if (draft.draftFolderId == folder.id && window.lacks(draft)) removeUnchanged(draft)
                } else {
                    upload(server, folder, window.uidValidity, draft)
                }
            } catch (e: MailException) {
                if (!e.concernsMessages()) throw e
            }
        }
        deleteStale(server, accountId)
    }

    /** Below the window the server was not asked, and after a rebuild of the folder the uid says nothing. */
    private fun FolderWindow.lacks(draft: OutgoingEntity): Boolean {
        val uid = draft.draftUid ?: return false
        val known = uidValidity == null || draft.draftValidity == null || uidValidity == draft.draftValidity
        return known && uid !in flags && (complete || uid >= (flags.keys.minOrNull() ?: Long.MAX_VALUE))
    }

    /** Someone may have opened or changed it in this very moment. */
    private suspend fun removeUnchanged(draft: OutgoingEntity) {
        val now = dao.get(draft.id) ?: return
        if (now != draft || open.containsKey(draft.id)) return
        dao.forgetUpload(draft.id)
        dao.delete(draft.id)
        withContext(Dispatchers.IO) { files.delete(draft.id) }
    }

    private suspend fun upload(server: MailServer, folder: FolderEntity, validity: Long?, draft: OutgoingEntity) {
        if (dao.attachments(draft.id).any { !it.ready }) return // it would be uploaded without them
        findLost(server, folder, validity, draft)
        val messageId = newMessageId(db.senderOf(draft)?.address ?: return)
        val mail = db.toMail(draft, files, messageId, draft.changedAt) ?: return
        if (mail.files.any { !it.file.canRead() }) return
        // Noted before: if the answer gets lost, the next attempt finds what this one has left.
        if (dao.setUploading(draft.id, messageId) == 0) return
        val told = server.append(folder.serverId, mail, draft = true)
        withContext(NonCancellable) {
            val uid = told ?: server.find(folder.serverId, messageId)
            db.withTransaction {
                val now = dao.get(draft.id)
                if (now?.state == OutgoingState.DRAFT) {
                    dao.makeStale(draft.id)
                    dao.setUploaded(draft.id, folder.id, uid, validity, draft.changedAt)
                    dao.setUploading(draft.id, null)
                } else if (uid != null) {
                    // Sent or discarded meanwhile.
                    dao.insertStale(StaleDraft(folderId = folder.id, uid = uid, uidValidity = validity))
                }
            }
        }
    }

    /** An earlier upload may have arrived although its answer did not. */
    private suspend fun findLost(server: MailServer, folder: FolderEntity, validity: Long?, draft: OutgoingEntity) {
        val uid = server.find(folder.serverId, draft.messageIdHeader ?: return) ?: return
        dao.insertStale(StaleDraft(folderId = folder.id, uid = uid, uidValidity = validity))
        dao.setUploading(draft.id, null)
    }

    private suspend fun deleteStale(server: MailServer, accountId: Long) {
        for ((place, stale) in dao.staleOfAccount(accountId).groupBy { it.folderId to it.uidValidity }) {
            val folder = db.folders().get(place.first) ?: continue
            try {
                server.delete(folder.serverId, stale.map { it.uid }, place.second)
            } catch (e: MailException) {
                if (!e.concernsMessages()) throw e
                if (e.problem != MailProblem.MESSAGE_GONE) continue // the next fetch tries again
            }
            db.withTransaction {
                for (draft in stale) db.messages().idOf(folder.id, draft.uid)?.let { db.messages().delete(it) }
                dao.deleteStale(stale.map { it.id })
            }
        }
    }
}
