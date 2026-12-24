package eu.clearmail.app.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import eu.clearmail.app.notify.mailChannel

private fun Context.openFirst(vararg intents: Intent) {
    for (intent in intents) {
        try {
            return startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            // Not every phone has every page.
        }
    }
}

private fun Context.appPage() = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
private fun Context.noticePage() = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)

/** All notifications of clearmail. */
fun Context.openNoticeSettings() = openFirst(noticePage(), appPage())

/** Sound and display for one account. */
fun Context.openAccountNoticeSettings(accountId: Long) = openFirst(
    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName)
        .putExtra(Settings.EXTRA_CHANNEL_ID, mailChannel(accountId)),
    noticePage(), appPage(),
)

/** The list in which the user can take clearmail out of saving battery. */
fun Context.openBatterySettings() = openFirst(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), appPage())

/** The page on which a restricted app is freed. */
fun Context.openAppSettings() = openFirst(appPage())
