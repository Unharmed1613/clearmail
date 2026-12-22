package eu.clearmail.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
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
    /** Buttons. */
    val action: Color,
    val onAction: Color,
    /** Titles, unread messages. */
    val heading: Color,
    /** Additions, messages already read. */
    val body: Color,
    /** Links, focus, the dot for unread. */
    val mark: Color,
    /** Field borders. */
    val line: Color,
    /** Errors. */
    val error: Color,
)

private val LightColors = ClearColors(
    page = Color(0xFFEAF2F8),
    raised = Color(0xFFFFFFFF),
    soft = Color(0xFFD5E6F5),
    tint = Color(0xFFC3D8E9),
    action = Color(0xFF0F304A),
    onAction = Color(0xFFFFFFFF),
    heading = Color(0xFF0F304A),
    body = Color(0xFF38566E),
    mark = Color(0xFF2D628C),
    line = Color(0xFF5F7F99),
    error = Color(0xFFA4161A),
)

private val DarkColors = ClearColors(
    page = Color(0xFF00070D),
    raised = Color(0xFF142C3E),
    soft = Color(0xFF0B1F2E),
    tint = Color(0xFF23445D),
    action = Color(0xFFB6CFE3),
    onAction = Color(0xFF00070D),
    heading = Color(0xFFFFFFFF),
    body = Color(0xFFFFFFFF),
    mark = Color(0xFF8FB9DC),
    line = Color(0xFF6A91B0),
    error = Color(0xFFFFB4AB),
)

val LocalClearColors: ProvidableCompositionLocal<ClearColors> = staticCompositionLocalOf { LightColors }

val clearColors: ClearColors
    @Composable @ReadOnlyComposable get() = LocalClearColors.current

@Composable
fun ClearMailTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colors = if (darkTheme) DarkColors else LightColors
    val base = if (darkTheme) darkColorScheme() else lightColorScheme()
    CompositionLocalProvider(LocalClearColors provides colors) {
        val scrim = if (darkTheme) colors.page else colors.heading
        MaterialTheme(colorScheme = base.with(colors, scrim), content = content)
    }
}

/** Fills the Material roles from the table, so that no Material default colour shows. */
private fun ColorScheme.with(c: ClearColors, scrim: Color) = copy(
    primary = c.action,
    onPrimary = c.onAction,
    primaryContainer = c.action,
    onPrimaryContainer = c.onAction,
    inversePrimary = c.tint,
    secondary = c.mark,
    onSecondary = c.raised,
    secondaryContainer = c.tint,
    onSecondaryContainer = c.heading,
    tertiary = c.mark,
    onTertiary = c.raised,
    tertiaryContainer = c.tint,
    onTertiaryContainer = c.heading,
    background = c.page,
    onBackground = c.heading,
    surface = c.page,
    onSurface = c.heading,
    surfaceVariant = c.soft,
    onSurfaceVariant = c.body,
    surfaceTint = c.action,
    inverseSurface = c.heading,
    inverseOnSurface = c.page,
    surfaceBright = c.raised,
    surfaceDim = c.soft,
    surfaceContainerLowest = c.raised,
    surfaceContainerLow = c.raised,
    surfaceContainer = c.raised,
    surfaceContainerHigh = c.raised,
    surfaceContainerHighest = c.soft,
    outline = c.line,
    outlineVariant = c.tint,
    error = c.error,
    onError = c.page,
    errorContainer = c.soft,
    onErrorContainer = c.error,
    scrim = scrim,
    primaryFixed = c.tint,
    primaryFixedDim = c.soft,
    onPrimaryFixed = c.heading,
    onPrimaryFixedVariant = c.body,
    secondaryFixed = c.tint,
    secondaryFixedDim = c.soft,
    onSecondaryFixed = c.heading,
    onSecondaryFixedVariant = c.body,
    tertiaryFixed = c.tint,
    tertiaryFixedDim = c.soft,
    onTertiaryFixed = c.heading,
    onTertiaryFixedVariant = c.body,
)
