package eu.clearmail.app.push

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import eu.clearmail.app.App
import kotlinx.coroutines.launch

/** After a restart of the phone and after an update of the app, the two moments when Android lets a service start by itself. */
class PushStarter : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        (context.applicationContext as App).graph.scope.launch {
            try {
                startPush(context)
            } finally {
                pending.finish()
            }
        }
    }
}
