package eu.clearmail.app.tile

import android.app.PendingIntent
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import eu.clearmail.app.notify.OPEN_INBOX
import eu.clearmail.app.notify.openingIntent

/** Opens the inbox from the quick settings. */
class InboxTile : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        // It opens something and is no switch, so it never looks turned on.
        tile.state = Tile.STATE_INACTIVE
        tile.updateTile()
    }

    override fun onClick() {
        if (isLocked) unlockAndRun(::open) else open()
    }

    private fun open() = TileServiceCompat.startActivityAndCollapse(
        this, PendingIntentActivityWrapper(this, 0, openingIntent(this, OPEN_INBOX, 0), PendingIntent.FLAG_UPDATE_CURRENT, false),
    )
}
