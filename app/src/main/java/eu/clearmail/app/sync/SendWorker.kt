package eu.clearmail.app.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import eu.clearmail.app.App
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.async

private const val WORK = "send"
private const val FIRST_RETRY_SECONDS = 30L

/** Empties the outbox when there is a network, also after the app has been closed or the phone restarted. */
class SendWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as App).graph
        // Not in the scope of this work: a newer one replaces it while a message may be on its way.
        return if (graph.scope.async { graph.outbox.sendDue() }.await()) Result.retry() else Result.success()
    }
}

fun scheduleSending(context: Context, delayMillis: Long) {
    val request = OneTimeWorkRequestBuilder<SendWorker>()
        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
        .setInitialDelay(delayMillis, TimeUnit.MILLISECONDS)
        .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, FIRST_RETRY_SECONDS, TimeUnit.SECONDS)
        .build()
    WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, request)
}
