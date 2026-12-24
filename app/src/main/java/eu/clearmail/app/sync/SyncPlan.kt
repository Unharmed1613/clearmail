package eu.clearmail.app.sync

import eu.clearmail.app.mail.Flags
import eu.clearmail.app.mail.FolderWindow
import eu.clearmail.app.mail.MessageFlag

/** What has to happen on the phone so that a folder matches the server. All by uid. */
data class SyncPlan(
    val reset: Boolean, val delete: Set<Long>, val fetch: List<Long>, val flags: Map<Long, Flags>,
    /** From this uid on, the phone has the folder without gaps. */
    val lowest: Long = Long.MIN_VALUE,
)

/** [pending]: flag changes the server does not have yet; they win. [SyncPlan.fetch] is newest first. */
fun planSync(
    storedValidity: Long?,
    local: Map<Long, Flags>,
    pending: Map<Long, Set<MessageFlag>>,
    window: FolderWindow,
): SyncPlan {
    val server = window.flags
    if (storedValidity != null && window.uidValidity != null && storedValidity != window.uidValidity) {
        return SyncPlan(true, emptySet(), server.keys.sortedDescending(), emptyMap())
    }
    // Below the window the server was not asked, so nothing is known about those messages.
    val lowest = if (window.complete) Long.MIN_VALUE else server.keys.minOrNull() ?: Long.MAX_VALUE
    val delete = local.keys.filter { it >= lowest && it !in server }.toSet()
    val flags = buildMap {
        for ((uid, theirs) in server) {
            val ours = local[uid] ?: continue
            val changed = pending[uid].orEmpty()
            val merged = theirs.copy(
                seen = if (MessageFlag.SEEN in changed) ours.seen else theirs.seen,
                flagged = if (MessageFlag.FLAGGED in changed) ours.flagged else theirs.flagged,
                answered = if (MessageFlag.ANSWERED in changed) ours.answered else theirs.answered,
            )
            if (merged != ours) put(uid, merged)
        }
    }
    return SyncPlan(false, delete, (server.keys - local.keys).sortedDescending(), flags, lowest)
}
