package eu.clearmail.app.tile

import android.Manifest
import android.content.Intent
import android.service.quicksettings.TileService
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InboxTileTest {
    @Test
    fun androidFindsTheTileAndOnlyAndroidMayUseIt() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val found = context.packageManager.queryIntentServices(Intent(TileService.ACTION_QS_TILE).setPackage(context.packageName), 0)
        val service = found.single().serviceInfo
        assertEquals("eu.clearmail.app.tile.InboxTile", service.name)
        assertTrue(service.exported)
        assertEquals(Manifest.permission.BIND_QUICK_SETTINGS_TILE, service.permission)
    }
}
