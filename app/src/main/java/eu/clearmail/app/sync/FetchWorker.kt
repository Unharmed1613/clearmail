package eu.clearmail.app.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.clearmail.app.App
import eu.clearmail.app.data.MailDb
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

private const val FETCH = "fetch"
private const val CHANGES = "changes"

/** The shortest that Android allows. */
private const val FETCH_MINUTES = 15L

private val withNetwork = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

/** Fetches the inboxes when the app is closed. It never asks for a retry: the next run is one. */
class FetchWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as App).graph
        // Not in the scope of this work, so that Android does not cut a request in two when it ends it.
        graph.scope.async { graph.fetchInBackground() }.await()
        return Result.success()
    }
}

/** Takes to the servers what the user has done in a notification. What fails goes with the next fetch. */
class ChangesWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as App).graph
        graph.scope.async { graph.engine.sendChanges() }.await()
        return Result.success()
    }
}

fun scheduleFetching(context: Context, on: Boolean) {
    val manager = WorkManager.getInstance(context)
    if (!on) {
        manager.cancelUniqueWork(FETCH)
        return
    }
    val request = PeriodicWorkRequestBuilder<FetchWorker>(FETCH_MINUTES, TimeUnit.MINUTES).setConstraints(withNetwork).build()
    // Kept, because starting the app must not put the next fetch off again and again.
    manager.enqueueUniquePeriodicWork(FETCH, ExistingPeriodicWorkPolicy.KEEP, request)
}

fun scheduleChanges(context: Context) {
    val request = OneTimeWorkRequestBuilder<ChangesWorker>().setConstraints(withNetwork).build()
    WorkManager.getInstance(context).enqueueUniqueWork(CHANGES, ExistingWorkPolicy.REPLACE, request)
}

/** As long as there is an account. Never returns. */
suspend fun keepFetching(context: Context, db: MailDb) =
    db.accounts().count().map { it > 0 }.distinctUntilChanged().collect { scheduleFetching(context, it) }
