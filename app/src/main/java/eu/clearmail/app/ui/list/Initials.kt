package eu.clearmail.app.ui.list

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import eu.clearmail.app.ui.theme.clearColors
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

/** Only for the eye: the name stands next to it. */
@Composable
fun InitialsBadge(name: String?, address: String?, modifier: Modifier = Modifier) {
    val c = clearColors
    val (back, letter) = when (initialsColor(address)) {
        0 -> c.action to c.onAction
        1 -> c.mark to c.page
        2 -> c.body to c.page
        3 -> c.tint to c.heading
        4 -> c.soft to c.heading
        5 -> c.soft to c.mark
        6 -> c.page to c.mark
        else -> c.page to c.heading
    }
    Box(modifier.size(40.dp).clip(CircleShape).background(back).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
        // Follows the size of the circle, not the font size of the phone.
        val size = with(LocalDensity.current) { 15.dp.toSp() }
        Text(initials(name, address), color = letter, fontSize = size, lineHeight = size, fontWeight = FontWeight.Medium, maxLines = 1)
    }
}
