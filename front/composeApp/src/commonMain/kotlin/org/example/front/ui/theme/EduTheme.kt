package org.example.front.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColorScheme = lightColorScheme(
    primary = Color(0xFF1D5EB8),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFE0EBFF),
    onPrimaryContainer = Color(0xFF0E3A76),
    secondary = Color(0xFF3F6FA4),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFE4EDFA),
    onSecondaryContainer = Color(0xFF1B3C64),
    tertiary = Color(0xFF2A8A87),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFD9F0EE),
    onTertiaryContainer = Color(0xFF083D3A),
    background = Color(0xFFF6F8FC),
    onBackground = Color(0xFF1B2533),
    surface = Color(0xFFFFFFFF),
    surfaceDim = Color(0xFFDCE3EE),
    surfaceBright = Color(0xFFFFFFFF),
    onSurface = Color(0xFF1B2533),
    surfaceVariant = Color(0xFFEEF2F8),
    onSurfaceVariant = Color(0xFF4E5D72),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F8FD),
    surfaceContainer = Color(0xFFF2F5FB),
    surfaceContainerHigh = Color(0xFFEAF0FA),
    surfaceContainerHighest = Color(0xFFE2EAF6),
    error = Color(0xFFB35D53),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD5),
    onErrorContainer = Color(0xFF410002),
    outline = Color(0xFFBAC5D6),
    outlineVariant = Color(0xFFD8E0EC)
)

private val DarkColorScheme = darkColorScheme(
    primary = Color(0xFFADC8F6),
    onPrimary = Color(0xFF06306B),
    primaryContainer = Color(0xFF224882),
    onPrimaryContainer = Color(0xFFDBE8FF),
    secondary = Color(0xFFAEC3E2),
    onSecondary = Color(0xFF193657),
    secondaryContainer = Color(0xFF2A476B),
    onSecondaryContainer = Color(0xFFDDE8F8),
    tertiary = Color(0xFF8ACDC7),
    onTertiary = Color(0xFF0B423F),
    tertiaryContainer = Color(0xFF225E5A),
    onTertiaryContainer = Color(0xFFD2EFEC),
    background = Color(0xFF0F151D),
    onBackground = Color(0xFFE2EAF5),
    surface = Color(0xFF171F29),
    surfaceDim = Color(0xFF101722),
    surfaceBright = Color(0xFF303B4A),
    onSurface = Color(0xFFE2EAF5),
    surfaceVariant = Color(0xFF222C39),
    onSurfaceVariant = Color(0xFFAAB7CA),
    surfaceContainerLowest = Color(0xFF0C121A),
    surfaceContainerLow = Color(0xFF161E29),
    surfaceContainer = Color(0xFF1D2633),
    surfaceContainerHigh = Color(0xFF263241),
    surfaceContainerHighest = Color(0xFF2C3A4A),
    error = Color(0xFFFFB8AE),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF8A3B33),
    onErrorContainer = Color(0xFFFFDAD5),
    outline = Color(0xFF506075),
    outlineVariant = Color(0xFF3C4859)
)

private val AppTypography = Typography(
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 22.sp,
        lineHeight = 28.sp
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 16.sp,
        lineHeight = 24.sp
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 18.sp
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Medium,
        fontSize = 11.sp,
        lineHeight = 14.sp
    )
)

private val AppShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun EduTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        typography = AppTypography,
        shapes = AppShapes,
        content = content
    )
}
