package eu.clearmail.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ProvidableCompositionLocal
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** The app's colour roles. No other colours are used. */
@Immutable
data class ClearColors(
    /** Screen background. */
    val page: Color,
    /** Rows, dialogs. */
    val raised: Color,
    /** Quiet areas, hints. */
    val soft: Color,
    /** Selected entries. */
    val tint: Color,
    /** Buttons, and all text and icons to touch. */
    val action: Color,
    val onAction: Color,
    /** Titles, unread messages. */
    val heading: Color,
    /** Additions, messages already read. */
    val body: Color,
    /** Signs that do nothing: the dot for unread, the star, the paper clip, the cursor. */
    val mark: Color,
    /** Field borders. */
    val line: Color,
    /** Errors. */
    val error: Color,
)

/** The names of this app for roles of the shared scheme (ClearScheme.kt). */
private fun ColorScheme.roles() = ClearColors(
    page = background,
    raised = surfaceContainer,
    soft = surfaceContainerHighest,
    tint = primaryContainer,
    action = primary,
    onAction = onPrimary,
    heading = onSurface,
    body = onSurfaceVariant,
    mark = tertiary,
    line = outline,
    error = error,
)

private val LightColors = ClearLight.roles()
private val DarkColors = ClearDark.roles()

val LocalClearColors: ProvidableCompositionLocal<ClearColors> = staticCompositionLocalOf { LightColors }

val clearColors: ClearColors
    @Composable @ReadOnlyComposable get() = LocalClearColors.current

@Composable
fun ClearMailTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    CompositionLocalProvider(LocalClearColors provides if (darkTheme) DarkColors else LightColors) {
        MaterialTheme(colorScheme = if (darkTheme) ClearDark else ClearLight, content = content)
    }
}
