package org.example.front.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF1677FF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E9FF),
    onPrimaryContainer = Color(0xFF0A3A80),
    secondary = Color(0xFF4C8BFF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE3EEFF),
    onSecondaryContainer = Color(0xFF173D79),
    tertiary = Color(0xFF20A39E),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD7F5F1),
    onTertiaryContainer = Color(0xFF004E4A),
    background = Color(0xFFF2F4F8),
    onBackground = Color(0xFF1F2A37),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1F2A37),
    surfaceVariant = Color(0xFFE8EDF5),
    onSurfaceVariant = Color(0xFF526075),
    error = Color(0xFFD93025),
    onError = Color(0xFFFFFFFF),
    outline = Color(0xFFC1CAD8)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFF8BB8FF),
    onPrimary = Color(0xFF002E68),
    primaryContainer = Color(0xFF0F3F86),
    onPrimaryContainer = Color(0xFFD7E7FF),
    secondary = Color(0xFF9CC2FF),
    onSecondary = Color(0xFF11305F),
    secondaryContainer = Color(0xFF1D467F),
    onSecondaryContainer = Color(0xFFDFEAFF),
    tertiary = Color(0xFF7CD9D2),
    onTertiary = Color(0xFF003734),
    tertiaryContainer = Color(0xFF00514D),
    onTertiaryContainer = Color(0xFFB8F2EE),
    background = Color(0xFF0F141B),
    onBackground = Color(0xFFE6EDF6),
    surface = Color(0xFF161C24),
    onSurface = Color(0xFFE6EDF6),
    surfaceVariant = Color(0xFF1E2732),
    onSurfaceVariant = Color(0xFFAAB8C8),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    outline = Color(0xFF465364)
)

private val AppTypography = Typography()

@Composable
fun EduTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = AppTypography,
        content = content
    )
}
