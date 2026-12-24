package eu.clearmail.app.ui.list

import android.content.res.Resources
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.sync.MoveKind

/** Null: not offered. */
data class FolderActions(val archive: MoveKind?, val delete: MoveKind?, val spam: MoveKind?)

/** What can be done with the messages in a folder. [available]: the folders of the account. */
fun actionsIn(kind: FolderKind, available: Set<FolderKind>): FolderActions {
    if (kind == FolderKind.DRAFTS) return FolderActions(null, null, null)
    val archive = when (kind) {
        FolderKind.INBOX, FolderKind.OTHER -> MoveKind.ARCHIVE
        FolderKind.ARCHIVE, FolderKind.SPAM, FolderKind.TRASH -> MoveKind.INBOX
        FolderKind.SENT, FolderKind.DRAFTS -> null
    }
    val delete = if (kind == FolderKind.TRASH || FolderKind.TRASH !in available) MoveKind.FOREVER else MoveKind.TRASH
    val spam = MoveKind.SPAM.takeIf { kind == FolderKind.INBOX || kind == FolderKind.OTHER || kind == FolderKind.ARCHIVE }
    return FolderActions(archive?.takeIf { it.target in available }, delete, spam?.takeIf { it.target in available })
}

/** For rows of several accounts together: what at least one of them has. */
fun actionsFor(each: List<FolderActions>) = FolderActions(
    each.firstNotNullOfOrNull { it.archive },
    // For good only if nothing can go to a trash: the question must not come for messages that need none.
    MoveKind.TRASH.takeIf { trash -> each.any { it.delete == trash } } ?: each.firstNotNullOfOrNull { it.delete },
    each.firstNotNullOfOrNull { it.spam },
)

/** What happens to a row. */
sealed interface RowAction {
    data class Move(val kind: MoveKind) : RowAction
    data class Flag(val flag: MessageFlag, val value: Boolean) : RowAction
}

private fun starring(row: ConversationRow) = RowAction.Flag(MessageFlag.FLAGGED, !row.flagged)
private fun reading(row: ConversationRow) = RowAction.Flag(MessageFlag.SEEN, !row.seen)

/** What a swipe does with a row in this folder; null: it cannot be swiped. */
fun swiped(action: SwipeAction, kind: FolderKind, available: Set<FolderKind>, row: ConversationRow): RowAction? {
    if (kind == FolderKind.DRAFTS) return null
    val actions = actionsIn(kind, available)
    return when (action) {
        SwipeAction.ARCHIVE -> actions.archive?.let(RowAction::Move)
        SwipeAction.DELETE -> actions.delete?.let(RowAction::Move)
        SwipeAction.STAR -> starring(row)
        SwipeAction.SEEN -> reading(row)
        SwipeAction.NONE -> null
    }
}

/** All that can be done with a row, for screen readers. */
fun allActions(kind: FolderKind, available: Set<FolderKind>, row: ConversationRow): List<RowAction> {
    if (kind == FolderKind.DRAFTS) return emptyList()
    val moves = actionsIn(kind, available).run { listOfNotNull(archive, delete, spam) }
    return moves.map(RowAction::Move) + starring(row) + reading(row)
}

/** [from]: the folder the messages are in. */
fun moveName(res: Resources, kind: MoveKind, from: FolderKind): String = res.getString(
    when (kind) {
        MoveKind.ARCHIVE -> R.string.archive
        MoveKind.TRASH, MoveKind.FOREVER -> R.string.delete
        MoveKind.SPAM -> R.string.to_spam
        MoveKind.INBOX -> if (from == FolderKind.SPAM) R.string.not_spam else R.string.to_inbox
    },
)

fun moveIcon(kind: MoveKind): Int = when (kind) {
    MoveKind.ARCHIVE -> R.drawable.ic_archive
    MoveKind.TRASH, MoveKind.FOREVER -> R.drawable.ic_delete
    MoveKind.SPAM -> R.drawable.ic_spam
    MoveKind.INBOX -> R.drawable.ic_inbox
}

fun RowAction.name(res: Resources, from: FolderKind): String = when (this) {
    is RowAction.Move -> moveName(res, kind, from)
    is RowAction.Flag -> res.getString(
        if (flag == MessageFlag.FLAGGED) {
            if (value) R.string.star else R.string.unstar
        } else {
            if (value) R.string.mark_read else R.string.mark_unread
        },
    )
}

val RowAction.icon: Int
    get() = when (this) {
        is RowAction.Move -> moveIcon(kind)
        is RowAction.Flag -> if (flag == MessageFlag.FLAGGED) {
            if (value) R.drawable.ic_star else R.drawable.ic_star_outline
        } else {
            if (value) R.drawable.ic_read else R.drawable.ic_unread
        }
    }
