package eu.clearmail.app.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import eu.clearmail.app.Graph
import eu.clearmail.app.R
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.push.PushState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** How an account gets its messages. */
data class Delivery(
    val accountId: Long,
    val email: String,
    val push: Boolean,
    /** Null: push does not run. */
    val pushState: PushState?,
    val fetchedAt: Long?,
    val problem: MailProblem?,
) {
    override fun toString() = "Delivery($accountId)"
}

fun deliveries(graph: Graph): Flow<List<Delivery>> =
    combine(graph.db.accounts().observeAll(), graph.db.folders().withUnread(), graph.push.states) { accounts, folders, states ->
        accounts.map { account ->
            val inbox = folders.find { it.accountId == account.id && it.kind == FolderKind.INBOX }
            Delivery(account.id, account.email, account.push && !account.pushRefused, states[account.id], inbox?.fetchedAt, account.problem)
        }
    }

/** When the inbox was last in step with the server. */
@Composable
fun fetchedText(account: Delivery, time: (Long) -> String): String =
    if (account.fetchedAt == null) stringResource(R.string.never_fetched) else stringResource(R.string.fetched_at, time(account.fetchedAt))
