package se.andynet.skyapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import se.andynet.skyapp.data.ThemeMode

@Composable
fun isDark(mode: ThemeMode): Boolean = when (mode) {
    ThemeMode.AUTO -> isSystemInDarkTheme()
    ThemeMode.LIGHT -> false
    ThemeMode.DARK -> true
}

/**
 * Light theme (PLAN.md D26): the "grouped list" look. A light grey background, white rows
 * and cards on top, and a fixed, deeper blue accent instead of the wallpaper's pale one.
 */
private val LightScheme = lightColorScheme(
    primary = Color(0xFF1B5FA8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3E3F8),
    onPrimaryContainer = Color(0xFF0B2A4D),
    secondary = Color(0xFF4A5D78),
    onSecondary = Color(0xFFFFFFFF),
    // Selected rows, the active tab, chips: a soft blue that still reads on white.
    secondaryContainer = Color(0xFFD6E4F5),
    onSecondaryContainer = Color(0xFF12263F),
    tertiary = Color(0xFF6A5A8C),
    onTertiary = Color(0xFFFFFFFF),
    background = Color(0xFFECEFF3),
    onBackground = Color(0xFF161B22),
    surface = Color(0xFFECEFF3),
    onSurface = Color(0xFF161B22),
    surfaceVariant = Color(0xFFE1E6EC),
    onSurfaceVariant = Color(0xFF4F5966),
    // Rows, cards and value boxes sit on the grey background as white.
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF7F8FA),
    surfaceContainer = Color(0xFFFFFFFF),
    surfaceContainerHigh = Color(0xFFFFFFFF),
    surfaceContainerHighest = Color(0xFFE6EAEF),
    surfaceTint = Color(0xFF1B5FA8),
    outline = Color(0xFF79818C),
    outlineVariant = Color(0xFFC9CFD7),
)

/** Dark: Material You colours from the wallpaper (always available on minSdk 36). */
@Composable
fun SkyTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val scheme = if (isDark(mode)) dynamicDarkColorScheme(ctx) else LightScheme
    MaterialTheme(colorScheme = scheme, content = content)
}
