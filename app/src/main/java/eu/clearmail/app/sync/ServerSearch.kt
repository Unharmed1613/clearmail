package eu.clearmail.app.sync

import eu.clearmail.app.data.FolderEntity
import eu.clearmail.app.data.FolderKind
import eu.clearmail.app.data.MailDb
import eu.clearmail.app.mail.MailException
import eu.clearmail.app.mail.MailProblem
import eu.clearmail.app.mail.MailServer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch

private const val HITS_PER_FOLDER = 50

/** Where a search looks, in this order. Spam, trash and drafts are left out. */
private val searchedKinds = listOf(FolderKind.INBOX, FolderKind.SENT, FolderKind.ARCHIVE, FolderKind.OTHER)

/** [more]: a folder has older hits than those that were fetched. */
class AccountHits(val accountId: Long, val messageIds: Set<Long>, val more: Boolean, val problem: MailProblem?)

/** Looks for messages on the mail servers of the accounts, also for those the phone does not have. What is found is stored. */
class ServerSearch(private val db: MailDb, private val engine: SyncEngine) {
    /** After each folder what its account has so far, and at last its problem. All accounts at the same time. */
    fun search(words: List<String>): Flow<AccountHits> = channelFlow {
        for (account in db.accounts().all()) launch {
            val found = LinkedHashSet<Long>()
            var more = false
            val problem = engine.onServer(account.id) { server ->
                val folders = db.folders().ofAccount(account.id).filter { it.kind in searchedKinds }.sortedWith(compareBy({ searchedKinds.indexOf(it.kind) }, { it.name }))
                var answered = false
                var refused: MailException? = null
                for (folder in folders) {
                    try {
                        more = search(server, folder, words, found) || more
                        answered = true
                    } catch (e: MailException) {
                        if (!e.concernsMessages()) throw e
                        refused = e
                    }
                    send(AccountHits(account.id, found.toSet(), more, null))
                }
                // Otherwise it would look as if there were no such messages.
                if (!answered) refused?.let { throw it }
            }
            send(AccountHits(account.id, found.toSet(), more, problem))
        }
    }

    /** Returns whether there are more hits than were fetched. */
    private suspend fun search(server: MailServer, folder: FolderEntity, words: List<String>, found: MutableSet<Long>): Boolean {
        var hits = server.search(folder.serverId, words)
        val validity = hits.uidValidity
        if (folder.uidValidity == null) {
            db.folders().setUidValidity(folder.id, validity)
        } else if (validity != null && validity != folder.uidValidity) {
            // The uids on the phone mean other messages by now.
            engine.syncFolder(server, folder.id)
            hits = server.search(folder.serverId, words)
        }
        val uids = hits.uids.take(HITS_PER_FOLDER)
        val unknown = uids.filter { db.messages().idOf(folder.id, it) == null }
        if (unknown.isNotEmpty()) engine.storeFound(folder.id, server.headers(folder.serverId, unknown))
        uids.mapNotNullTo(found) { db.messages().idOf(folder.id, it) }
        return hits.uids.size > uids.size
    }
}
