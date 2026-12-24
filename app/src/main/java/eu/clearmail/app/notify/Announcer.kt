package eu.clearmail.app.notify

import eu.clearmail.app.data.AccountEntity
import eu.clearmail.app.data.AnnouncementState
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.data.OpenAnnouncement
import eu.clearmail.app.sync.ID_BLOCK
import eu.clearmail.app.sync.MoveKind
import eu.clearmail.app.sync.shouldTell
import eu.clearmail.app.ui.list.actionsIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Android shows at most 50 notifications of an app, and nobody reads that many. */
private const val PER_ACCOUNT = 8
private const val AT_ALL = 40

/** A large fetch stores its messages in blocks. They share a sound. */
private const val SOUND_PAUSE = 10_000L

/**
 * Keeps the notifications in step with what is stored: who has fetched, the app, the regular work or push, makes no difference.
 * [inFront]: the user is looking at the app and needs no notification.
 */
class Announcer(
    private val db: MailDb,
    private val board: NoticeBoard,
    private val inFront: StateFlow<Boolean>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val one = Mutex()
    private val soundAt = HashMap<Long, Long>()

    /** May run as often as it likes. */
    suspend fun update() = one.withLock {
        val accounts = db.accounts().all()
        board.setAccounts(accounts.associate { it.id to it.email })
        val allowed = board.status().allowed
        // What nobody could see is not made up for later.
        if (inFront.value || !allowed) db.announcements().allDone() else db.announcements().settle()

        val open = db.announcements().open().first()
        val chosen = open.groupBy { it.accountId }.values.flatMap { it.take(PER_ACCOUNT) }
            .sortedByDescending { it.receivedAt }.take(AT_ALL).groupBy { it.accountId }
        for (account in accounts) {
            val all = open.filter { it.accountId == account.id }
            showMails(account, chosen[account.id].orEmpty(), all)
            if (allowed) tellProblem(account)
        }
        open.filter { it.state == AnnouncementState.WAITING }.map { it.messageId }.chunked(ID_BLOCK).forEach { db.announcements().setShown(it) }
    }

    private suspend fun showMails(account: AccountEntity, chosen: List<OpenAnnouncement>, all: List<OpenAnnouncement>) {
        val now = clock()
        val pause = soundAt[account.id]?.let { now - it in 0 until SOUND_PAUSE } == true
        val alert = !pause && chosen.isNotEmpty() && all.any { it.state == AnnouncementState.WAITING }
        if (alert) soundAt[account.id] = now
        val actions = if (chosen.isEmpty()) null else actionsIn(FolderKind.INBOX, db.folders().ofAccount(account.id).map { it.kind }.toSet())
        val mails = chosen.map {
            MailNotice(
                it.messageId, it.fromName?.takeIf(String::isNotBlank) ?: it.fromAddress, it.subject, it.preview, it.receivedAt,
                canArchive = actions?.archive == MoveKind.ARCHIVE,
                // Without a trash it would be for good, and that needs a question first.
                canDelete = actions?.delete == MoveKind.TRASH,
            )
        }
        board.showMails(account.id, account.email, mails, all.size, alert)
    }

    private suspend fun tellProblem(account: AccountEntity) {
        val problem = account.problem ?: return board.removeProblem(account.id)
        if (account.problemTold) return
        val fetchedAt = db.folders().ofAccount(account.id).firstOrNull { it.kind == FolderKind.INBOX }?.fetchedAt
        if (!shouldTell(problem, account.failures, fetchedAt, clock())) return
        board.showProblem(account.id, account.email, problem)
        db.accounts().setProblemTold(account.id)
    }

    /** Updates at every change. Never returns. */
    suspend fun run() = combine(db.announcements().open(), db.accounts().observeAll(), inFront) { _, _, _ -> }.conflate().collect { update() }
}
