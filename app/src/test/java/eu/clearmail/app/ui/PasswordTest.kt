package eu.clearmail.app.ui

import eu.clearmail.app.ui.setup.withoutLineBreaks
import org.junit.Assert.assertEquals
import org.junit.Test

class PasswordTest {
    @Test
    fun onlyLineBreaksAreLeftOut() {
        assertEquals("ab cd ", "ab cd \r\n".withoutLineBreaks())
        assertEquals("abcd", "ab\ncd".withoutLineBreaks())
    }
}
