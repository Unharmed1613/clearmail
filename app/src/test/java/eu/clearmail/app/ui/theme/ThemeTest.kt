package eu.clearmail.app.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import eu.clearmail.app.ui.list.badgeColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private val schemes = mapOf("light" to ClearLight, "dark" to ClearDark)

    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    private fun check(what: String, least: Double, a: Color, b: Color) =
        assertTrue("$what: ${contrast(a, b)}", contrast(a, b) >= least)

    private fun forBoth(test: (String, ColorScheme) -> Unit) = schemes.forEach { (name, scheme) -> test(name, scheme) }

    @Test
    fun theInitialsAreReadable() = forBoth { name, scheme ->
        for (i in 0..7) badgeColors(i, scheme).let { (circle, letter) -> check("$name $i", 4.5, letter, circle) }
    }

    @Test
    fun theCircleIsVisibleInTheListAndInTheMessage() = forBoth { name, scheme ->
        for (i in 0..7) for (ground in listOf(scheme.background, scheme.surfaceContainer)) {
            check("$name $i", 1.1, badgeColors(i, scheme).first, ground)
        }
    }

    @Test
    fun noTwoBadgesLookTheSame() = forBoth { name, scheme ->
        assertEquals(name, 8, (0..7).map { badgeColors(it, scheme) }.toSet().size)
    }

    @Test
    fun whatCanBeTouchedIsReadableOnEverySurface() = forBoth { name, scheme ->
        val surfaces = with(scheme) { listOf(background, surfaceContainerLow, surfaceContainer, surfaceContainerHigh, surfaceContainerHighest) }
        surfaces.forEachIndexed { i, surface -> check("$name $i", 4.5, scheme.primary, surface) }
    }

    @Test
    fun theThumbOfAQuietSwitchIsVisible() = forBoth { name, scheme ->
        check(name, 4.5, scheme.onTertiaryContainer, scheme.tertiaryContainer)
    }
}
