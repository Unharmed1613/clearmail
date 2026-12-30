package eu.clearmail.app.notify

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import eu.clearmail.app.App
import eu.clearmail.app.Graph
import eu.clearmail.app.MainActivity
import eu.clearmail.app.mail.MessageFlag
import eu.clearmail.app.sync.MoveKind
import eu.clearmail.app.sync.scheduleChanges
import kotlinx.coroutines.launch

/** What the user can do in a notification. The id belongs to a message, for [DISMISS_ACCOUNT] to an account. */
enum class NoticeAction { ARCHIVE, DELETE, SEEN, DISMISS, DISMISS_ACCOUNT }

/** What a tap opens. The id stands in the address of the intent. */
const val OPEN_MESSAGE = "eu.clearmail.app.OPEN_MESSAGE"
const val OPEN_INBOX = "eu.clearmail.app.OPEN_INBOX"
const val OPEN_ACCOUNT = "eu.clearmail.app.OPEN_ACCOUNT"
const val OPEN_NOTIFICATIONS = "eu.clearmail.app.OPEN_NOTIFICATIONS"

/** Android tells pending intents apart by action and address, not by their extras. So the id has to be in the address. */
private fun address(what: String, id: Long): Uri = Uri.parse("clearmail:$what/$id")

fun Intent.noticeId(): Long? = data?.schemeSpecificPart?.substringAfter('/', "")?.toLongOrNull()

fun noticeIntent(context: Context, action: NoticeAction, id: Long): PendingIntent = PendingIntent.getBroadcast(
    context, 0, Intent(context, NoticeReceiver::class.java).setAction(action.name).setData(address(action.name, id)),
    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

/** Also for the tile in the quick settings. */
fun openingIntent(context: Context, what: String, id: Long): Intent =
    Intent(context, MainActivity::class.java).setAction(what).setData(address(what, id))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)

fun openIntent(context: Context, what: String, id: Long): PendingIntent = PendingIntent.getActivity(
    context, 0, openingIntent(context, what, id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
)

class NoticeReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = NoticeAction.entries.find { it.name == intent.action } ?: return
        val id = intent.noticeId() ?: return
        val graph = (context.applicationContext as App).graph
        val pending = goAsync()
        graph.scope.launch {
            try {
                graph.act(context.applicationContext, action, id)
            } finally {
                pending.finish()
            }
        }
    }
}

/** First on the phone, so that nothing is lost when Android ends the app right after it. Scheduled work tells the server. */
suspend fun Graph.act(context: Context, action: NoticeAction, id: Long) {
    // It stays where the account has no such folder. Then its notification has to stay, too.
    val left = when (action) {
        NoticeAction.ARCHIVE -> moves.move(setOf(id), MoveKind.ARCHIVE, offerUndo = false)
        NoticeAction.DELETE -> moves.move(setOf(id), MoveKind.TRASH, offerUndo = false)
        else -> emptySet()
    }
    when (action) {
        NoticeAction.SEEN -> engine.setFlag(setOf(id), MessageFlag.SEEN, true)
        NoticeAction.DISMISS_ACCOUNT -> db.announcements().accountDone(id)
        else -> Unit
    }
    if (action != NoticeAction.DISMISS_ACCOUNT && id !in left) db.announcements().setDone(listOf(id))
    announcer.update()
    if (action in setOf(NoticeAction.ARCHIVE, NoticeAction.DELETE, NoticeAction.SEEN)) scheduleChanges(context)
}
