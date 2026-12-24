package eu.clearmail.app.sync

import eu.clearmail.app.mail.MessageHeader

/** So much a message may be older than the last fetch and still be new. Clocks of servers go wrong, but rarely by more. */
private const val CLOCK_TOLERANCE = 24 * 60 * 60 * 1000L

/**
 * Whether a message in an inbox arrived since the last fetch and nobody has read it. [newestUid]: the highest one of the last fetch
 * that went through to its end; null before the first. An old message that was put back has a new uid, but keeps its date.
 */
fun isNew(header: MessageHeader, newestUid: Long?, fetchedAt: Long?): Boolean =
    newestUid != null && header.uid > newestUid && !header.flags.seen && header.receivedAt >= (fetchedAt ?: 0) - CLOCK_TOLERANCE

/** The same message keeps it when it comes back from another folder. */
fun announcementKey(header: MessageHeader, uidValidity: Long?): String =
    header.messageId?.takeIf(String::isNotBlank) ?: "uid $uidValidity ${header.uid}"
