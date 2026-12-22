package eu.clearmail.core

import net.thunderbird.legacy.logging.Log
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class LogTest {
    private class Explosive {
        override fun toString(): String = error("must not be formatted")
    }

    @After
    fun tearDown() {
        Log.sink = null
    }

    @Test
    fun withoutASinkNothingIsFormatted() {
        Log.sink = null
        Log.d("tag", "Hello %s", Explosive())
    }

    @Test
    fun theSinkGetsTheFormattedMessage() {
        val lines = mutableListOf<String>()
        Log.sink = Log.Sink { level, tag, message, _ -> lines += "$level/$tag: $message" }

        Log.d("tag", "Hello %d", 5)

        assertEquals(listOf("d/tag: Hello 5"), lines)
    }

    @Test
    fun aMessageThatDoesNotFitItsArgumentsDoesNotThrow() {
        val lines = mutableListOf<String>()
        Log.sink = Log.Sink { _, _, message, _ -> lines += message }

        Log.w("tag", "Hello %d", "five")

        assertEquals(listOf("Hello %d"), lines)
    }
}
