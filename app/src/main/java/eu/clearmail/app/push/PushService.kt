package eu.clearmail.app.push

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import eu.clearmail.app.App
import eu.clearmail.app.notify.AndroidNoticeBoard
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

private const val WAITING = 2

/** Keeps the app alive while [Push] waits. There is nothing else in it. */
class PushService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null
    private var lastStart = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        try {
            ServiceCompat.startForeground(
                this, WAITING, AndroidNoticeBoard.waiting(this), if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
            )
        } catch (e: IllegalStateException) {
            // Android brings the service back by itself, but does not always let it to the foreground.
            if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
            stopSelf()
            return START_NOT_STICKY
        }
        if (work?.isActive != true) begin()
        return START_STICKY
    }

    private fun begin() {
        val push = (application as App).graph.push
        work = scope.launch {
            push.run()
            launch(Dispatchers.Main) {
                // Turned on again in this very moment: then a start has come that does not end with this one.
                work = null
                if (!stopSelfResult(lastStart)) begin()
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}

/** Does nothing if no account uses push. False: Android does not allow it now. */
suspend fun startPush(context: Context): Boolean {
    val app = context.applicationContext as App
    if (app.graph.db.accounts().all().none { it.push && !it.pushRefused }) return true
    return try {
        ContextCompat.startForegroundService(app, Intent(app, PushService::class.java))
        true
    } catch (e: IllegalStateException) {
        if (Build.VERSION.SDK_INT < 31 || e !is ForegroundServiceStartNotAllowedException) throw e
        false
    }
}
