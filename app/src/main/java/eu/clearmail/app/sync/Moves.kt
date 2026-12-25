package eu.clearmail.app.sync

import androidx.room.withTransaction
import eu.clearmail.app.data.BodyFiles
import eu.clearmail.app.data.FolderEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.MoveRow
import eu.clearmail.app.data.PendingMove
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MailServer
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update

private const val MOVE_BLOCK = 50

/** SQLite takes at most 999 values in older versions of Android. */
internal const val ID_BLOCK = 500

/** [FOREVER] is the only one that cannot be undone. */
enum class MoveKind(val target: FolderKind?) {
    ARCHIVE(FolderKind.ARCHIVE), TRASH(FolderKind.TRASH), SPAM(FolderKind.SPAM), INBOX(FolderKind.INBOX), FOREVER(null)
}

/**
 * Either to a folder of a [kind] or to the one with [folderId]; the other is null.
 * [from]: message to the folder it was in. [left]: so many stayed, because their account has no such folder.
 */
class Moved(val id: Long, val kind: MoveKind?, val folderId: Long?, val from: Map<Long, Long>, val left: Int)

/**
 * Moving and deleting. Both count at once on the phone and wait in the table of pending moves until the server has them.
 * A message keeps its row, and so its id, when it changes its folder; that is what makes undoing possible afterwards.
 */
class Moves(private val db: MailDb, private val files: BodyFiles) {
    private val ids = AtomicLong()
    private val undoable = MutableStateFlow<Moved?>(null)
    private val refused = Channel<Int>(Channel.UNLIMITED)

    /** What can be undone, until [forget]. Never [MoveKind.FOREVER]. */
    val last: StateFlow<Moved?> = undoable

    /** So many messages the server refused to move; they are back where they were. */
    val returned: Flow<Int> = refused.receiveAsFlow()

    /**
     * Returns the messages that could not be moved, because their account has no such folder.
     * [offerUndo] false: done in a notification. The app must not offer to undo it when it opens much later.
     */
    suspend fun move(messageIds: Set<Long>, kind: MoveKind, offerUndo: Boolean = true): Set<Long> {
        val (from, left) = move(messageIds, forever = kind == MoveKind.FOREVER) { account ->
            db.folders().ofAccount(account).firstOrNull { it.kind == kind.target }
        }
        if (offerUndo && from.isNotEmpty() && kind != MoveKind.FOREVER) undoable.value = Moved(ids.incrementAndGet(), kind, null, from, left.size)
        return left
    }

    /** Returns the messages of other accounts, which stay where they are. */
    suspend fun moveTo(messageIds: Set<Long>, folderId: Long): Set<Long> {
        val (from, left) = move(messageIds, forever = false) { account -> db.folders().get(folderId)?.takeIf { it.accountId == account } }
        if (from.isNotEmpty()) undoable.value = Moved(ids.incrementAndGet(), null, folderId, from, left.size)
        return left
    }

    /** Returns what was moved from where, and what stayed. [target]: the folder in an account, null if it has none. */
    private suspend fun move(
        messageIds: Set<Long>, forever: Boolean, target: suspend (accountId: Long) -> FolderEntity?,
    ): Pair<Map<Long, Long>, Set<Long>> {
        val from = mutableMapOf<Long, Long>()
        val left = mutableSetOf<Long>()
        db.withTransaction {
            val targets = mutableMapOf<Long, FolderEntity?>()
            for (block in messageIds.chunked(ID_BLOCK)) {
                val moves = mutableListOf<PendingMove>()
                val back = mutableListOf<Long>()
                for (place in db.moves().places(block)) {
                    val shown = place.shownFolderId ?: continue // on its way out for good
                    val goal = if (forever) null else targets.getOrPut(place.accountId) { target(place.accountId) }?.id
                    when {
                        goal == null && !forever -> left += place.messageId
                        goal == shown -> Unit
                        else -> {
                            from[place.messageId] = shown
                            if (goal == place.folderId && place.handedTo == null) back += place.messageId
                            else moves += PendingMove(messageId = place.messageId, targetFolderId = goal, handedTo = place.handedTo)
                        }
                    }
                }
                db.moves().put(moves)
                db.moves().forget(back)
            }
        }
        return from to left
    }

    /** Also when the server has moved the messages already. False: not all came back. */
    suspend fun undo(moved: Moved): Boolean {
        forget(moved)
        return db.withTransaction {
            var all = true
            val folders = moved.from.values.toSet().filterTo(HashSet()) { db.folders().get(it) != null }
            for (block in moved.from.keys.chunked(ID_BLOCK)) {
                val places = db.moves().places(block)
                val (possible, impossible) = places.partition { moved.from.getValue(it.messageId) in folders }
                if (impossible.isNotEmpty() || places.size < block.size) all = false
                // Once the server was asked, it may have moved them although no answer came: then this is a move as well.
                val (waiting, gone) = possible.partition { it.folderId == moved.from.getValue(it.messageId) && it.handedTo == null }
                db.moves().forget(waiting.map { it.messageId })
                db.moves().put(gone.map { PendingMove(messageId = it.messageId, targetFolderId = moved.from.getValue(it.messageId), handedTo = it.handedTo) })
            }
            all
        }
    }

    /** Its message on the screen has gone. */
    fun forget(moved: Moved) = undoable.update { if (it?.id == moved.id) null else it }

    /** Takes what waits to the server. Called with the lock of the account, after its flags: they belong to the old uids. */
    suspend fun send(server: MailServer, accountId: Long) {
        var returned = 0
        for (row in db.moves().ofAccount(accountId)) if (row.handedTo != null && row.handedTo != row.targetFolderId) settle(server, row)
        try {
            for ((way, rows) in db.moves().ofAccount(accountId).groupBy { it.folderId to it.targetFolderId }) {
                val folder = db.folders().get(way.first) ?: continue
                val target = way.second?.let { db.folders().get(it) ?: continue }
                for (block in rows.chunked(MOVE_BLOCK)) returned += send(server, folder, target, block)
            }
        } finally {
            if (returned > 0) refused.trySend(returned)
        }
    }

    /** The user has changed their mind after the server was asked and before its answer came. So first: where is the message? */
    private suspend fun settle(server: MailServer, row: MoveRow) {
        val asked = row.handedTo?.let { db.folders().get(it) }
        val before = db.folders().get(row.folderId) ?: return
        val there = if (asked == null || find(server, before, row) != null) null else find(server, asked, row)
        deletingFiles(db, files) {
            val double = if (asked != null && there != null) place(row.messageId, asked, there) else emptyList()
            val folderId = if (there != null) row.handedTo else row.folderId
            if (row.targetFolderId == folderId) db.moves().delete(listOf(row.id)) else db.moves().setHandedTo(listOf(row.id), null)
            double
        }
    }

    /** Returns how many the server refused. One bad message must not hold up the others. */
    private suspend fun send(server: MailServer, folder: FolderEntity, target: FolderEntity?, rows: List<MoveRow>): Int {
        try {
            if (target == null) deleteForGood(server, folder, rows) else moveOnServer(server, folder, target, rows)
            return 0
        } catch (e: MailException) {
            if (!e.concernsMessages()) throw e
            if (e.problem == MailProblem.SERVER && rows.size > 1) {
                var returned = 0
                for (row in rows) returned += send(server, folder, target, listOf(row))
                return returned
            }
            db.moves().delete(rows.map { it.id })
            return if (e.problem == MailProblem.SERVER) rows.size else 0
        }
    }

    private suspend fun deleteForGood(server: MailServer, folder: FolderEntity, rows: List<MoveRow>) {
        // Without it the uids could mean other messages by now.
        val validity = folder.uidValidity ?: validityFor(server, folder, rows) ?: throw MailException(MailProblem.SERVER)
        server.delete(folder.serverId, rows.map { it.uid }, validity)
        deletingFiles(db, files) { rows.map { it.messageId }.onEach { db.messages().delete(it) } }
    }

    /** For a folder that was never fetched, such as the trash. Null if one of the uids does not mean its message. */
    private suspend fun validityFor(server: MailServer, folder: FolderEntity, rows: List<MoveRow>): Long? {
        val validity = server.window(folder.serverId, 1).uidValidity ?: return null
        return validity.takeIf { rows.all { find(server, folder, it) == it.uid } }
    }

    private suspend fun moveOnServer(server: MailServer, folder: FolderEntity, target: FolderEntity, rows: List<MoveRow>) {
        db.moves().setHandedTo(rows.map { it.id }, target.id)
        val known = server.move(folder.serverId, rows.map { it.uid }, target.serverId, folder.uidValidity)
        val (told, untold) = rows.partition { it.uid in known }
        // Together: every change makes an open list read its folder again.
        if (told.isNotEmpty()) deletingFiles(db, files) { told.flatMap { arrived(it, target, known[it.uid]) } }
        for (row in untold) {
            val uid = find(server, target, row)
            deletingFiles(db, files) { arrived(row, target, uid) }
        }
    }

    /** Also finds what an earlier attempt has moved whose answer was lost. */
    private suspend fun find(server: MailServer, target: FolderEntity, row: MoveRow): Long? = try {
        row.messageIdHeader?.let { server.find(target.serverId, it) }
    } catch (e: MailException) {
        if (!e.concernsMessages()) throw e
        null
    }

    /** Returns the messages that are deleted on the phone. Null as [uid]: the next fetch of the target brings the message again. */
    private suspend fun arrived(row: MoveRow, target: FolderEntity, uid: Long?): List<Long> {
        if (db.messages().get(row.messageId) == null) return emptyList()
        if (uid == null) {
            db.messages().delete(row.messageId)
            return listOf(row.messageId)
        }
        val double = place(row.messageId, target, uid)
        val now = db.moves().of(row.messageId)
        when {
            // The user has undone it while the server was moving.
            now == null -> db.moves().put(listOf(PendingMove(messageId = row.messageId, targetFolderId = row.folderId)))
            // Also when the user has chosen another target meanwhile and then this one again.
            now.id == row.id || now.targetFolderId == target.id -> db.moves().delete(listOf(now.id))
            else -> db.moves().setHandedTo(listOf(now.id), null)
        }
        return double
    }

    /** Returns the message that had this place and is deleted. */
    private suspend fun place(messageId: Long, folder: FolderEntity, uid: Long): List<Long> {
        val double = db.messages().idOf(folder.id, uid)?.takeIf { it != messageId }
        if (double != null) db.messages().delete(double)
        db.messages().setPlace(messageId, folder.id, uid)
        return listOfNotNull(double)
    }
}
