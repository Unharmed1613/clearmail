package eu.clearmail.app.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale

private const val COLORS = 8
private val spaces = Regex("\\s+")

/** "MM" for Max Mustermann, the first letter of the address without a name, "?" without both. */
fun initials(name: String?, address: String?): String {
    val letters = name.orEmpty().split(spaces).mapNotNull(::firstLetter)
    return when {
        letters.size > 1 -> letters.first() + letters.last()
        letters.size == 1 -> letters.first()
        else -> address?.let(::firstLetter) ?: "?"
    }
}

/** A whole character, also when it takes two Kotlin chars. */
private fun firstLetter(word: String): String? {
    var i = 0
    while (i < word.length) {
        val letter = word.codePointAt(i)
        if (Character.isLetterOrDigit(letter)) return String(Character.toChars(Character.toUpperCase(letter)))
        i += Character.charCount(letter)
    }
    return null
}

/** The same address always has the same color. */
fun initialsColor(address: String?): Int = Math.floorMod(address.orEmpty().trim().lowercase(Locale.ROOT).hashCode(), COLORS)

/** Circle and letters for 0..7. */
fun badgeColors(index: Int, scheme: ColorScheme): Pair<Color, Color> = with(scheme) {
    when (index) {
        0 -> primary to onPrimary
        1 -> tertiary to background
        2 -> onSurfaceVariant to background
        3 -> tertiaryContainer to primary
        4 -> surfaceContainerHighest to onSurface
        5 -> surfaceContainerHighest to tertiary
        6 -> secondaryContainer to tertiary
        else -> secondaryContainer to onSurface
    }
}

/** Only for the eye: the name stands next to it. */
@Composable
fun InitialsBadge(name: String?, address: String?, modifier: Modifier = Modifier) {
    val (back, letter) = badgeColors(initialsColor(address), MaterialTheme.colorScheme)
    Box(modifier.size(40.dp).clip(CircleShape).background(back).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        // Follows the size of the circle, not the font size of the phone.
        val size = with(LocalDensity.current) { 15.dp.toSp() }
        Text(initials(name, address), color = letter, fontSize = size, lineHeight = size, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
