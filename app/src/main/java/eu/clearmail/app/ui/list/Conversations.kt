package eu.clearmail.app.ui.list

import eu.clearmail.app.data.MessageRow
import java.util.Locale

/** A line of a list: a conversation, or a single message where conversations are not shown. */
data class ConversationRow(
    /** The conversation, or the message with a minus before it. */
    val key: Long,
    val accountId: Long,
    /** In this list. */
    val newest: MessageRow,
    /** In this list. */
    val messageIds: Set<Long>,
    /** The senders, oldest first, each once. Empty: unknown. */
    val people: List<String>,
    /** All messages the screen of the conversation shows. */
    val size: Int,
    val seen: Boolean,
    val flagged: Boolean,
    val hasAttachments: Boolean,
) {
    override fun toString() = "ConversationRow($key)"
}

private fun MessageRow.sender() = fromName ?: fromAddress.orEmpty()

fun single(message: MessageRow) = ConversationRow(
    -message.id, message.accountId, message, setOf(message.id), listOf(message.sender()), 1, message.seen, message.flagged, message.hasAttachments,
)

/** [sizes]: by conversation; those with a single message may be missing. Newest first. */
fun conversationsOf(rows: List<MessageRow>, sizes: Map<Long, Int>): List<ConversationRow> =
    rows.sortedByDescending { it.receivedAt }.groupBy { it.conversationId ?: -it.id }.map { (key, messages) ->
        val newest = messages.first()
        if (messages.size == 1) return@map single(newest).copy(key = key, size = sizes[key] ?: 1)
        ConversationRow(
            key = key,
            accountId = newest.accountId,
            newest = newest,
            messageIds = messages.mapTo(LinkedHashSet()) { it.id },
            people = messages.asReversed().distinctBy { (it.fromAddress ?: it.sender()).lowercase(Locale.ROOT) }.map { it.sender() },
            size = maxOf(sizes[key] ?: 1, messages.distinctBy { it.messageIdHeader ?: it.id }.size),
            seen = messages.all { it.seen },
            flagged = messages.any { it.flagged },
            hasAttachments = messages.any { it.hasAttachments },
        )
    }

/** "Anna, Ben, Eva", with more people "Anna … Eva". */
fun namesLine(people: List<String>, unknown: String): String {
    val names = people.map { it.ifEmpty { unknown } }
    return if (names.size > 3) "${names.first()} … ${names.last()}" else names.joinToString(", ")
}

data class Position(val index: Int, val offset: Int)

/**
 * Where a list must go when its rows change; null: it finds the place itself. Whoever is at the top sees new messages. Whoever has scrolled down
 * stays where they are, although a list follows its first visible row, also to the top.
 */
fun positionAfter(before: List<ConversationRow>, now: List<ConversationRow>, index: Int, offset: Int): Position? {
    if (before.isEmpty() || before === now) return null
    if (index == 0 && offset == 0) return Position(0, 0).takeIf { now.firstOrNull()?.key != before.first().key }
    val places = HashMap<Long, Int>()
    now.forEachIndexed { place, row -> places[row.key] = place }
    val first = before.getOrNull(index) ?: return null
    val moved = places[first.key]?.let { now[it].newest.receivedAt > first.newest.receivedAt } ?: return null
    if (!moved || places[first.key] == index) return null
    for (next in index + 1 until before.size) {
        val place = places[before[next].key] ?: continue
        if (now[place].newest.receivedAt <= before[next].newest.receivedAt) return Position(place, 0)
    }
    return null
}
