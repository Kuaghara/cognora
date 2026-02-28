package org.example.front.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF6B7CFF),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE7EBFF),
    onPrimaryContainer = Color(0xFF2B2F72),
    secondary = Color(0xFF8C7CFF),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEFEAFF),
    onSecondaryContainer = Color(0xFF3B2F79),
    tertiary = Color(0xFFA99AFD),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF1EDFF),
    onTertiaryContainer = Color(0xFF4E4292),
    background = Color(0xFFF7F6FF),
    onBackground = Color(0xFF222344),
    surface = Color(0xFFFFFBFF),
    onSurface = Color(0xFF222344),
    surfaceVariant = Color(0xFFECEBFA),
    onSurfaceVariant = Color(0xFF61628A),
    error = Color(0xFFEF4444),
    onError = Color(0xFFFFFFFF),
    outline = Color(0xFFB9B7D8)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFB6BEFF),
    onPrimary = Color(0xFF282E74),
    primaryContainer = Color(0xFF3B469A),
    onPrimaryContainer = Color(0xFFE7EBFF),
    secondary = Color(0xFFC1B8FF),
    onSecondary = Color(0xFF352B71),
    secondaryContainer = Color(0xFF4B3F8B),
    onSecondaryContainer = Color(0xFFEFEAFF),
    tertiary = Color(0xFFD1C8FF),
    onTertiary = Color(0xFF443B83),
    tertiaryContainer = Color(0xFF5C529E),
    onTertiaryContainer = Color(0xFFF1EDFF),
    background = Color(0xFF15162B),
    onBackground = Color(0xFFE8E8FF),
    surface = Color(0xFF1B1C35),
    onSurface = Color(0xFFE8E8FF),
    surfaceVariant = Color(0xFF303153),
    onSurfaceVariant = Color(0xFFC6C6EA),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF690005),
    outline = Color(0xFF8C8CB5)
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
