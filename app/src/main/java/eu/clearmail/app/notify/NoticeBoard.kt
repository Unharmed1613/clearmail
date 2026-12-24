package eu.clearmail.app.notify

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationChannelGroup
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import eu.clearmail.app.R
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.ui.problemDetail

/** What a notification says about one message. */
data class MailNotice(
    val messageId: Long,
    val sender: String?,
    val subject: String?,
    val preview: String?,
    val at: Long,
    val canArchive: Boolean,
    val canDelete: Boolean,
) {
    override fun toString() = "MailNotice($messageId)"
}

/** [allowed]: Android shows notifications of clearmail at all. [blockedAccounts]: the user has turned off their channel. */
data class NoticeStatus(val allowed: Boolean, val blockedAccounts: Set<Long>)

/** The notifications on the phone. */
interface NoticeBoard {
    /** Each account has a channel of its own, named after its address. Everything about other accounts goes. */
    fun setAccounts(emails: Map<Long, String>)

    /** Replaces what is there of the account. [total]: how many there are, also those not in [mails]. [alert]: with a sound. */
    fun showMails(accountId: Long, email: String, mails: List<MailNotice>, total: Int, alert: Boolean)
    fun showProblem(accountId: Long, email: String, problem: MailProblem)
    fun removeProblem(accountId: Long)

    /** False: Android does not show it. */
    fun showTest(): Boolean
    fun status(): NoticeStatus
}

private const val MAIL_GROUP = "mail"
private const val PROBLEMS = "problems"
private const val PUSH = "push"
private const val ID = 1
private const val FIELD_LENGTH = 200

fun mailChannel(accountId: Long) = "mail_$accountId"

/** What others have written becomes one short line. Marks that turn the direction of writing could make it look like something else. */
internal fun noticeText(text: String?): String? = text
    ?.map { if (it.isISOControl() || it == '\u2028' || it == '\u2029') ' ' else it }?.joinToString("")
    ?.filterNot { it in '\u202A'..'\u202E' || it in '\u2066'..'\u2069' }
    ?.trim()?.replace(Regex(" {2,}"), " ")?.take(FIELD_LENGTH)?.ifEmpty { null }

@SuppressLint("MissingPermission") // Without the permission Android shows nothing; no reason to stop.
class AndroidNoticeBoard(private val context: Context) : NoticeBoard {
    private val manager = context.getSystemService(NotificationManager::class.java)

    /** What this process has shown last, by tag. Android drops updates that come too fast, so only changes are passed on. */
    private val shown = HashMap<String, Any>()

    private fun group(accountId: Long) = "account:$accountId"
    private fun tag(messageId: Long) = "mail:$messageId"
    private fun problemTag(accountId: Long) = "problem:$accountId"
    private fun active() = manager.activeNotifications.associateBy { it.tag }

    @Synchronized
    override fun setAccounts(emails: Map<Long, String>) {
        manager.createNotificationChannelGroup(NotificationChannelGroup(MAIL_GROUP, context.getString(R.string.new_mail)))
        for ((id, email) in emails) {
            manager.createNotificationChannel(
                NotificationChannel(mailChannel(id), email, NotificationManager.IMPORTANCE_DEFAULT).apply { group = MAIL_GROUP },
            )
        }
        manager.createNotificationChannel(
            NotificationChannel(PROBLEMS, context.getString(R.string.channel_problems), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val known = emails.keys.map(::mailChannel)
        for (channel in manager.notificationChannels) {
            if (channel.id.startsWith("mail_") && channel.id !in known) manager.deleteNotificationChannel(channel.id)
        }
        val gone = active().values.filter { note ->
            val account = note.notification.group?.removePrefix("account:")?.toLongOrNull() ?: note.tag?.removePrefix("problem:")?.toLongOrNull()
            account != null && account !in emails
        }
        for (note in gone) cancel(note.tag)
    }

    private fun cancel(tag: String) {
        manager.cancel(tag, ID)
        shown.remove(tag)
    }

    @Synchronized
    override fun showMails(accountId: Long, email: String, mails: List<MailNotice>, total: Int, alert: Boolean) {
        val group = group(accountId)
        val active = active()
        val wanted = mails.map { tag(it.messageId) }.toSet()
        for (note in active.values) if (note.notification.group == group && note.tag != group && note.tag !in wanted) cancel(note.tag)
        if (mails.isEmpty()) return cancel(group)

        for (mail in mails) {
            val tag = tag(mail.messageId)
            val before = shown[tag]
            // Shown before and not there any more: the user has just swiped it away.
            if (before == mail || (before != null && tag !in active)) continue
            manager.notify(tag, ID, mailNotification(accountId, mail))
            shown[tag] = mail
        }
        val summary = total to mails.map { it.sender to it.subject }
        if (alert || shown[group] != summary) {
            manager.notify(group, ID, summary(accountId, email, mails, total, alert))
            shown[group] = summary
        }
    }

    private fun builder(channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_notification)
        .setColor(ContextCompat.getColor(context, R.color.notification))
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setAutoCancel(true)

    /** For the lock screen, when the user hides what is private: neither who nor what. */
    private fun publicVersion(channel: String, text: String): Notification =
        builder(channel).setVisibility(NotificationCompat.VISIBILITY_PUBLIC).setContentTitle(context.getString(R.string.app_name)).setContentText(text).build()

    private fun newMails(count: Int) = context.resources.getQuantityString(R.plurals.new_mails, count, count)

    private fun mailNotification(accountId: Long, mail: MailNotice): Notification {
        val channel = mailChannel(accountId)
        val subject = noticeText(mail.subject) ?: context.getString(R.string.no_subject)
        val preview = noticeText(mail.preview)
        fun button(text: Int, action: NoticeAction) = NotificationCompat.Action(0, context.getString(text), noticeIntent(context, action, mail.messageId))
        return builder(channel)
            .setContentTitle(noticeText(mail.sender) ?: context.getString(R.string.unknown_sender))
            .setContentText(subject)
            .setStyle(NotificationCompat.BigTextStyle().bigText(if (preview == null) subject else "$subject\n$preview"))
            .setWhen(mail.at).setShowWhen(true)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setGroup(group(accountId)).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setSortKey((Long.MAX_VALUE - mail.at).toString().padStart(19, '0'))
            .setPublicVersion(publicVersion(channel, newMails(1)))
            .setContentIntent(openIntent(context, OPEN_MESSAGE, mail.messageId))
            .setDeleteIntent(noticeIntent(context, NoticeAction.DISMISS, mail.messageId))
            .apply {
                if (mail.canArchive) addAction(button(R.string.archive, NoticeAction.ARCHIVE))
                if (mail.canDelete) addAction(button(R.string.delete, NoticeAction.DELETE))
                addAction(button(R.string.mark_read_short, NoticeAction.SEEN))
            }.build()
    }

    private fun summary(accountId: Long, email: String, mails: List<MailNotice>, total: Int, alert: Boolean): Notification {
        val channel = mailChannel(accountId)
        val lines = NotificationCompat.InboxStyle().setSummaryText(email)
        for (mail in mails) {
            val sender = noticeText(mail.sender) ?: context.getString(R.string.unknown_sender)
            lines.addLine("$sender  ${noticeText(mail.subject) ?: context.getString(R.string.no_subject)}")
        }
        return builder(channel)
            .setContentTitle(newMails(total)).setContentText(email).setStyle(lines).setNumber(total)
            .setCategory(NotificationCompat.CATEGORY_EMAIL)
            .setGroup(group(accountId)).setGroupSummary(true).setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_SUMMARY)
            .setPublicVersion(publicVersion(channel, newMails(total)))
            .setContentIntent(openIntent(context, OPEN_INBOX, accountId))
            .setDeleteIntent(noticeIntent(context, NoticeAction.DISMISS_ACCOUNT, accountId))
            .setSilent(!alert)
            .build()
    }

    @Synchronized
    override fun showProblem(accountId: Long, email: String, problem: MailProblem) {
        val text = problemDetail(context.resources, problem)
        val open = if (problem == MailProblem.SIGN_IN) OPEN_ACCOUNT else OPEN_INBOX
        manager.notify(
            problemTag(accountId), ID,
            builder(PROBLEMS).setContentTitle(context.getString(R.string.problem_notice, email)).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setCategory(NotificationCompat.CATEGORY_ERROR).setOnlyAlertOnce(true)
                .setPublicVersion(publicVersion(PROBLEMS, context.getString(R.string.channel_problems)))
                .setContentIntent(openIntent(context, open, accountId)).build(),
        )
    }

    override fun removeProblem(accountId: Long) = manager.cancel(problemTag(accountId), ID)

    override fun showTest(): Boolean {
        val status = status()
        val channel = manager.notificationChannels.map { it.id }.firstOrNull { id ->
            id.startsWith("mail_") && id.removePrefix("mail_").toLongOrNull() !in status.blockedAccounts
        }
        if (!status.allowed || channel == null) return false
        manager.notify(
            "test", ID,
            builder(channel).setContentTitle(context.getString(R.string.test_notice)).setContentText(context.getString(R.string.test_notice_text))
                .setContentIntent(openIntent(context, OPEN_INBOX, 0)).build(),
        )
        return true
    }

    override fun status() = NoticeStatus(
        allowed = manager.areNotificationsEnabled() && (
            Build.VERSION.SDK_INT < 33 ||
                context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
            ),
        blockedAccounts = manager.notificationChannels.filter { channel ->
            val groupBlocked = Build.VERSION.SDK_INT >= 28 && channel.group?.let { manager.getNotificationChannelGroup(it)?.isBlocked } == true
            channel.id.startsWith("mail_") && (channel.importance == NotificationManager.IMPORTANCE_NONE || groupBlocked)
        }.mapNotNull { it.id.removePrefix("mail_").toLongOrNull() }.toSet(),
    )

    companion object {
        /** The one that stays while clearmail waits for new messages. The service shows it. */
        fun waiting(context: Context): Notification {
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(PUSH, context.getString(R.string.push), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
            )
            return NotificationCompat.Builder(context, PUSH).setSmallIcon(R.drawable.ic_notification)
                .setColor(ContextCompat.getColor(context, R.color.notification))
                .setContentTitle(context.getString(R.string.push_waiting))
                .setContentIntent(openIntent(context, OPEN_NOTIFICATIONS, 0))
                .setOngoing(true).setShowWhen(false).setSilent(true).build()
        }
    }
}
