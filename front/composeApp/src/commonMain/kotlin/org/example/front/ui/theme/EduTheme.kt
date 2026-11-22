package org.example.front.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight

internal val V10LightColorScheme = lightColorScheme(
    primary = UiTokens.Colors.primary,
    onPrimary = UiTokens.Colors.onPrimary,
    primaryContainer = UiTokens.Colors.primarySoft,
    onPrimaryContainer = UiTokens.Colors.primaryStrong,
    inversePrimary = UiTokens.Colors.accent,
    secondary = UiTokens.Colors.info,
    onSecondary = UiTokens.Colors.onPrimary,
    secondaryContainer = UiTokens.Colors.infoSoft,
    onSecondaryContainer = UiTokens.Colors.info,
    tertiary = UiTokens.Colors.warning,
    onTertiary = UiTokens.Colors.onPrimary,
    tertiaryContainer = UiTokens.Colors.warningSoft,
    onTertiaryContainer = UiTokens.Colors.warning,
    background = UiTokens.Colors.background,
    onBackground = UiTokens.Colors.text,
    surface = UiTokens.Colors.background,
    onSurface = UiTokens.Colors.text,
    surfaceVariant = UiTokens.Colors.surfaceMuted,
    onSurfaceVariant = UiTokens.Colors.textSecondary,
    surfaceTint = UiTokens.Colors.primary,
    inverseSurface = UiTokens.Colors.darkSurface,
    inverseOnSurface = UiTokens.Colors.darkText,
    error = UiTokens.Colors.error,
    onError = UiTokens.Colors.onPrimary,
    errorContainer = UiTokens.Colors.errorSoft,
    onErrorContainer = UiTokens.Colors.error,
    outline = UiTokens.Colors.borderStrong,
    outlineVariant = UiTokens.Colors.border,
    scrim = UiTokens.Colors.shadowScrim,
    surfaceBright = UiTokens.Colors.background,
    surfaceDim = UiTokens.Colors.canvas,
    surfaceContainerLowest = UiTokens.Colors.background,
    surfaceContainerLow = UiTokens.Colors.surface,
    surfaceContainer = UiTokens.Colors.surfaceMuted,
    surfaceContainerHigh = UiTokens.Colors.legacyBorder,
    surfaceContainerHighest = UiTokens.Colors.surfaceMuted,
)

internal val V10Typography = Typography(
    displayLarge = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Bold,
        fontSize = UiTokens.Typography.font34,
        lineHeight = UiTokens.Typography.line42,
    ),
    displayMedium = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Bold,
        fontSize = UiTokens.Typography.font31,
        lineHeight = UiTokens.Typography.line38,
    ),
    displaySmall = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Bold,
        fontSize = UiTokens.Typography.font30,
        lineHeight = UiTokens.Typography.line38,
    ),
    headlineLarge = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Bold,
        fontSize = UiTokens.Typography.font23,
        lineHeight = UiTokens.Typography.line30,
    ),
    headlineMedium = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font20,
        lineHeight = UiTokens.Typography.line28,
    ),
    headlineSmall = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font20,
        lineHeight = UiTokens.Typography.line26,
    ),
    titleLarge = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font20,
        lineHeight = UiTokens.Typography.line28,
    ),
    titleMedium = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font17,
        lineHeight = UiTokens.Typography.line24,
    ),
    titleSmall = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font16,
        lineHeight = UiTokens.Typography.line22,
    ),
    bodyLarge = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Normal,
        fontSize = UiTokens.Typography.font17,
        lineHeight = UiTokens.Typography.line27,
    ),
    bodyMedium = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Normal,
        fontSize = UiTokens.Typography.font16,
        lineHeight = UiTokens.Typography.line24,
    ),
    bodySmall = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.Normal,
        fontSize = UiTokens.Typography.font14,
        lineHeight = UiTokens.Typography.line21,
    ),
    labelLarge = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font14,
        lineHeight = UiTokens.Typography.line20,
    ),
    labelMedium = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font13,
        lineHeight = UiTokens.Typography.line18,
    ),
    labelSmall = TextStyle(
        fontFamily = UiTokens.Typography.uiSans,
        fontWeight = FontWeight.SemiBold,
        fontSize = UiTokens.Typography.font12,
        lineHeight = UiTokens.Typography.line17,
    ),
)

internal val V10Shapes = Shapes(
    extraSmall = RoundedCornerShape(UiTokens.Radius.radius8),
    small = RoundedCornerShape(UiTokens.Radius.radius12),
    medium = RoundedCornerShape(UiTokens.Radius.control),
    large = RoundedCornerShape(UiTokens.Radius.card),
    extraLarge = RoundedCornerShape(UiTokens.Radius.form),
)

/**
 * Keeps the existing application entry-point name while switching all Compose
 * Material roles to the frozen v10 light theme.
 *
 * v10 defines a light mobile experience only. The parameter remains for source
 * compatibility with the existing settings UI; it deliberately does not create
 * an unapproved dark palette.
 */
@Composable
fun EduTheme(
    darkTheme: Boolean = false,
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = V10LightColorScheme,
        typography = V10Typography,
        shapes = V10Shapes,
        content = content,
    )
}