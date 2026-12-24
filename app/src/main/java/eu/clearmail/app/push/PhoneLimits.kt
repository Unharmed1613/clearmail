package eu.clearmail.app.push

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager

/** What Android lets the app do in the background. The user can change both in the settings of the phone. */
interface PhoneLimits {
    /** "Restricted": no work at all while the app is closed. */
    val backgroundRestricted: Boolean

    /** The app may keep its connection while the phone sleeps. */
    val batteryExempt: Boolean
}

class AndroidLimits(private val context: Context) : PhoneLimits {
    override val backgroundRestricted
        get() = Build.VERSION.SDK_INT >= 28 && context.getSystemService(ActivityManager::class.java).isBackgroundRestricted
    override val batteryExempt
        get() = context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}
