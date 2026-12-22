package eu.clearmail.app.ui

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class WordingTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = ZonedDateTime.of(2026, 12, 22, 18, 0, 0, 0, zone)
    private val german = TimeWords("Gestern", "HH:mm", "d. MMM")
    private fun time(year: Int, month: Int, day: Int, hour: Int, minute: Int) =
        listTime(ZonedDateTime.of(year, month, day, hour, minute, 0, 0, zone).toInstant().toEpochMilli(), now, Locale.GERMANY, german)

    @Test
    fun todayIsATime() {
        assertEquals("14:05", time(2026, 12, 22, 14, 5))
        assertEquals("00:00", time(2026, 12, 22, 0, 0))
    }

    @Test
    fun yesterdayIsAWord() {
        assertEquals("Gestern", time(2026, 12, 21, 23, 59))
    }

    @Test
    fun olderMessagesHaveADate() {
        assertEquals("3. Dez.", time(2026, 12, 3, 9, 0))
        assertEquals("03.12.25", time(2025, 12, 3, 9, 0))
    }

    @Test
    fun aDateInTheFutureIsShownAsADate() = assertEquals("24. Dez.", time(2026, 12, 24, 9, 0))
}
