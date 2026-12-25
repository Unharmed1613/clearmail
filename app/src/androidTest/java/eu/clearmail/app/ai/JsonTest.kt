package eu.clearmail.app.ai

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

/** With the JSON reader of Android, which is another one than in the tests on the computer. */
@RunWith(AndroidJUnit4::class)
class JsonTest {
    @Test
    fun aDeeplyNestedAnswerIsNoAnswer() {
        assertNull(jsonOf("{\"data\":" + "[".repeat(1_000_000)))
        assertNull(jsonOf("no json"))
        assertEquals("b", jsonOf("{\"a\":\"b\"}")!!.getString("a"))
    }
}
