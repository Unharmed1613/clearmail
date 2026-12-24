package eu.clearmail.app.notify

import eu.clearmail.app.mail.MailProblem
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** What the phone would show. */
class FakeNoticeBoard : NoticeBoard {
    @Volatile var allowed = true
    val mails = ConcurrentHashMap<Long, List<MailNotice>>()
    val totals = ConcurrentHashMap<Long, Int>()
    val sounds = CopyOnWriteArrayList<Long>()
    val problems = ConcurrentHashMap<Long, MailProblem>()
    val problemsShown = CopyOnWriteArrayList<Long>()
    @Volatile var known = emptyMap<Long, String>()

    fun subjects() = mails.values.flatten().map { it.subject }

    override fun setAccounts(emails: Map<Long, String>) {
        known = emails
        mails.keys.retainAll(emails.keys)
        problems.keys.retainAll(emails.keys)
    }

    override fun showMails(accountId: Long, email: String, mails: List<MailNotice>, total: Int, alert: Boolean) {
        this.mails[accountId] = mails
        totals[accountId] = total
        if (alert) sounds += accountId
    }

    override fun showProblem(accountId: Long, email: String, problem: MailProblem) {
        problems[accountId] = problem
        problemsShown += accountId
    }

    override fun removeProblem(accountId: Long) {
        problems.remove(accountId)
    }

    @Volatile var blocked = emptySet<Long>()
    @Volatile var tests = 0

    override fun showTest() = allowed.also { if (it) tests++ }
    override fun status() = NoticeStatus(allowed, blocked)
}
