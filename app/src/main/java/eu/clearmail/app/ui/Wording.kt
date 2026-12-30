package eu.clearmail.app.ui

import android.content.res.Resources
import eu.clearmail.app.R
import eu.clearmail.app.ai.AiProblem
import eu.clearmail.app.ai.AiProvider
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.OutgoingRow
import eu.clearmail.app.data.OutgoingState
import eu.clearmail.app.data.SendProblem
import eu.clearmail.app.data.SwipeAction
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.parseAddresses
import eu.clearmail.app.sync.MoveKind
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** What went wrong, in a sentence. */
fun problemDetail(res: Resources, problem: MailProblem): String = res.getString(
    when (problem) {
        MailProblem.NO_CONNECTION -> R.string.problem_no_connection
        MailProblem.SIGN_IN -> R.string.problem_sign_in
        MailProblem.CERTIFICATE -> R.string.problem_certificate
        MailProblem.SERVER -> R.string.problem_server
        MailProblem.MESSAGE_GONE -> R.string.problem_message_gone
        MailProblem.NO_SPACE -> R.string.problem_no_space
    },
)

/** The line above a list: which account, and what is wrong with it. */
fun problemText(res: Resources, problem: MailProblem, email: String): String = res.getString(
    R.string.problem_of_account,
    email,
    if (problem == MailProblem.SIGN_IN) res.getString(R.string.problem_sign_in_short) else problemDetail(res, problem),
)

/** What happens to a message in the outbox, in a sentence. */
fun sendProblemText(res: Resources, row: OutgoingRow): String = res.getString(
    when (row.state) {
        OutgoingState.UNCLEAR -> R.string.send_unclear
        OutgoingState.FILING -> R.string.send_filing
        OutgoingState.SENDING -> R.string.sending_message
        OutgoingState.WAITING, OutgoingState.DRAFT, OutgoingState.FAILED -> when (row.problem) {
            null -> R.string.send_waiting
            SendProblem.NO_CONNECTION -> if (row.state == OutgoingState.WAITING) R.string.send_waiting else R.string.problem_no_connection
            SendProblem.SIGN_IN -> R.string.problem_sign_in
            SendProblem.CERTIFICATE -> R.string.problem_certificate
            SendProblem.SERVER -> R.string.problem_server
            SendProblem.REFUSED -> R.string.send_refused
            SendProblem.TOO_LARGE -> R.string.send_too_large
            SendProblem.FILE_MISSING -> R.string.send_file_missing
        }
    },
)

/** What was done with messages, beside "Undo". */
fun movedText(res: Resources, kind: MoveKind, messages: Int): String = res.getQuantityString(
    when (kind) {
        MoveKind.ARCHIVE -> R.plurals.archived
        MoveKind.TRASH, MoveKind.FOREVER -> R.plurals.moved_to_trash
        MoveKind.SPAM -> R.plurals.moved_to_spam
        MoveKind.INBOX -> R.plurals.moved_to_inbox
    },
    messages, messages,
)

/** [folder]: its name as the user knows it. */
fun movedText(res: Resources, folder: String, messages: Int): String = res.getQuantityString(R.plurals.moved_to_folder, messages, messages, folder)

/** What went wrong with the AI, in a sentence. The words of the provider are not shown, because they can contain parts of the key. */
fun aiProblemText(res: Resources, problem: AiProblem): String = res.getString(
    when (problem) {
        AiProblem.NO_CONNECTION -> R.string.ai_problem_no_connection
        AiProblem.TIMEOUT -> R.string.ai_problem_timeout
        AiProblem.KEY -> R.string.ai_problem_key
        AiProblem.CREDIT -> R.string.ai_problem_credit
        AiProblem.LIMIT -> R.string.ai_problem_limit
        AiProblem.MODEL -> R.string.ai_problem_model
        AiProblem.TOO_LARGE -> R.string.ai_problem_too_large
        AiProblem.REFUSED -> R.string.ai_problem_refused
        AiProblem.PROVIDER -> R.string.ai_problem_provider
        AiProblem.INCOMPLETE -> R.string.ai_problem_incomplete
        AiProblem.TEXT_CHANGED -> R.string.ai_problem_text_changed
    },
)

fun providerName(res: Resources, provider: AiProvider): String = when (provider) {
    AiProvider.CLAUDE -> "Claude"
    AiProvider.OPENAI -> "OpenAI"
    AiProvider.MISTRAL -> "Mistral"
    AiProvider.OWN -> res.getString(R.string.ai_own_server)
}

fun swipeName(res: Resources, action: SwipeAction): String = res.getString(
    when (action) {
        SwipeAction.ARCHIVE -> R.string.archive
        SwipeAction.DELETE -> R.string.delete
        SwipeAction.STAR -> R.string.star
        SwipeAction.SEEN -> R.string.read_or_unread
        SwipeAction.NONE -> R.string.nothing
    },
)

/** "Anna Berg, max@example.org" */
fun recipientNames(res: Resources, list: String): String =
    parseAddresses(list).run { valid.map { it.name ?: it.address } + invalid }.joinToString(", ").ifEmpty { res.getString(R.string.nobody_yet) }

/** Known folders in the language of the app, all others as the server names them. */
fun folderName(res: Resources, kind: FolderKind, name: String): String = when (kind) {
    FolderKind.INBOX -> res.getString(R.string.inbox)
    FolderKind.DRAFTS -> res.getString(R.string.folder_drafts)
    FolderKind.SENT -> res.getString(R.string.folder_sent)
    FolderKind.ARCHIVE -> res.getString(R.string.folder_archive)
    FolderKind.SPAM -> res.getString(R.string.folder_spam)
    FolderKind.TRASH -> res.getString(R.string.folder_trash)
    FolderKind.OTHER -> name
}

/** What [listTime] needs from the phone: [time] and [day] are patterns such as "HH:mm" and "d. MMM". */
class TimeWords(val yesterday: String, val time: String, val day: String)

/** As short as the list allows: a time, "Yesterday", a day, or a day with its year. */
fun listTime(at: Long, now: ZonedDateTime, locale: Locale, words: TimeWords): String {
    val moment = Instant.ofEpochMilli(at).atZone(now.zone)
    val formatter = when {
        moment.toLocalDate() == now.toLocalDate() -> DateTimeFormatter.ofPattern(words.time, locale)
        moment.toLocalDate() == now.toLocalDate().minusDays(1) -> return words.yesterday
        moment.year == now.year -> DateTimeFormatter.ofPattern(words.day, locale)
        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale)
    }
    return formatter.format(moment)
}
