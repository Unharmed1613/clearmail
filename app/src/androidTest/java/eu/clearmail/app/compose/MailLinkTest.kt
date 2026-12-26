package eu.clearmail.app.compose

import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MailLinkTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * Phones come with Gmail as the preferred app for the scheme alone. Android finds that entry before the choice
     * “Always” for clearmail and asks again each time, unless clearmail matches the link more closely.
     */
    @Test
    fun aMailLinkMatchesMoreThanItsScheme() {
        for (action in listOf(Intent.ACTION_SENDTO, Intent.ACTION_VIEW)) {
            for (link in listOf("mailto:max@example.org", "mailto:max@example.org?subject=Hi%20there&body=a%0Ab", "mailto:")) {
                for (browsable in listOf(false, true)) {
                    val intent = Intent(action, Uri.parse(link)).setPackage(context.packageName)
                    if (browsable) intent.addCategory(Intent.CATEGORY_BROWSABLE)
                    val match = context.packageManager.resolveActivity(intent, 0)?.match ?: 0
                    assertEquals(
                        "$action $link $browsable",
                        IntentFilter.MATCH_CATEGORY_SCHEME_SPECIFIC_PART, match and IntentFilter.MATCH_CATEGORY_MASK,
                    )
                }
            }
        }
    }
}
