package eu.clearmail.app.sync

import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MessageHeader

/** So much a message may be older than the last fetch and still be new. Clocks of servers go wrong, but rarely by more. */
private const val CLOCK_TOLERANCE = 24 * 60 * 60 * 1000L

/** The second rejection in a row is taken seriously: some servers reject a right password now and then. */
private const val REJECTIONS = 2
/** Other problems mostly pass by themselves: a train, a hotel, a server that restarts. */
private const val SILENT_FOR = 24 * 60 * 60 * 1000L
private const val REJECTED_PAUSE = 6 * 60 * 60 * 1000L

/**
 * Whether a message in an inbox arrived since the last fetch and nobody has read it. [newestUid]: the highest one of the last fetch
 * that went through to its end; null before the first. An old message that was put back has a new uid, but keeps its date.
 */
fun isNew(header: MessageHeader, newestUid: Long?, fetchedAt: Long?): Boolean =
    newestUid != null && header.uid > newestUid && !header.flags.seen && header.receivedAt >= (fetchedAt ?: 0) - CLOCK_TOLERANCE

/** The same message keeps it when it comes back from another folder. */
fun announcementKey(header: MessageHeader, uidValidity: Long?): String =
    header.messageId?.takeIf(String::isNotBlank) ?: "uid $uidValidity ${header.uid}"

/** Whether to fetch without the user having asked. Providers lock accounts after too many wrong passwords. */
fun dueInBackground(problem: MailProblem?, failures: Int, triedAt: Long?, now: Long): Boolean =
    problem != MailProblem.SIGN_IN || failures < REJECTIONS || triedAt == null || now - triedAt !in 0 until REJECTED_PAUSE

/** Whether the user must know, even if the app is closed. [inboxFetchedAt]: when the last fetch went well. */
fun shouldTell(problem: MailProblem?, failures: Int, inboxFetchedAt: Long?, now: Long): Boolean = when (problem) {
    null -> false
    MailProblem.SIGN_IN -> failures >= REJECTIONS
    else -> inboxFetchedAt != null && now - inboxFetchedAt > SILENT_FOR
}
