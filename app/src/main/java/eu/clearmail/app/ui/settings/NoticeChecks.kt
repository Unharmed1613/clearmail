package eu.clearmail.app.ui.settings

import eu.clearmail.app.notify.NoticeStatus
import eu.clearmail.app.push.PushState

/** What keeps new messages from being announced. */
enum class NoticeCheck { NOT_ALLOWED, ACCOUNT_BLOCKED, BACKGROUND_RESTRICTED, BATTERY_LIMITS_PUSH, PUSH_NOT_RUNNING }

/** The most important first. Empty: all is well. */
fun checksOf(
    status: NoticeStatus,
    backgroundRestricted: Boolean,
    batteryExempt: Boolean,
    pushAccounts: Set<Long>,
    states: Map<Long, PushState>,
): List<NoticeCheck> = buildList {
    if (!status.allowed) add(NoticeCheck.NOT_ALLOWED) else if (status.blockedAccounts.isNotEmpty()) add(NoticeCheck.ACCOUNT_BLOCKED)
    if (backgroundRestricted) add(NoticeCheck.BACKGROUND_RESTRICTED)
    if (pushAccounts.isNotEmpty() && !batteryExempt && !backgroundRestricted) add(NoticeCheck.BATTERY_LIMITS_PUSH)
    if (pushAccounts.any { it !in states }) add(NoticeCheck.PUSH_NOT_RUNNING)
}
