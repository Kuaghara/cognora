package org.example.front.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class UiTokensTest {

    @Test
    fun mapsCalibratedV10ColorsAndTypography() {
        assertEquals(Color(0xFF146655), UiTokens.Colors.primary)
        assertEquals(Color(0xFF0E4D40), UiTokens.Colors.primaryStrong)
        assertEquals(Color(0xFFE3F1EC), UiTokens.Colors.primarySoft)
        assertEquals(Color(0xFFFFFFFF), UiTokens.Colors.background)
        assertEquals(Color(0xFF15211D), UiTokens.Colors.text)
        assertEquals(Color(0xFF3E4D47), UiTokens.Colors.textSecondary)
        assertEquals(Color(0xFF55645E), UiTokens.Colors.hint)
        assertEquals(Color(0xFF7F938B), UiTokens.Colors.borderStrong)
        assertEquals(Color(0xFF22302B), UiTokens.Colors.readerText)
        assertEquals(Color(0xFF455692), UiTokens.Colors.reading)
        assertEquals(Color(0xFF2E5E7A), UiTokens.Colors.math)
        assertEquals(Color(0xFF7E4868), UiTokens.Colors.language)
        assertEquals(Color(0xFF7A5214), UiTokens.Colors.memorize)
        assertEquals(Color(0xFF94412A), UiTokens.Colors.review)
        assertEquals(13.sp, UiTokens.Typography.font13)
        assertEquals(15.sp, UiTokens.Typography.font15)
        assertEquals(16.sp, UiTokens.Typography.font16)
        assertEquals(18.sp, UiTokens.Typography.font18)
        assertEquals(28.sp, UiTokens.Typography.font28)
    }

    @Test
    fun mapsV10SpacingRadiusAndMotion() {
        assertEquals(4.dp, UiTokens.Spacing.space4)
        assertEquals(16.dp, UiTokens.Spacing.pageHorizontal)
        assertEquals(14.dp, UiTokens.Radius.control)
        assertEquals(18.dp, UiTokens.Radius.card)
        assertEquals(22.dp, UiTokens.Radius.form)
        assertEquals(150.milliseconds, UiTokens.Motion.fastDuration)
        assertEquals(220.milliseconds, UiTokens.Motion.baseDuration)
    }

    @Test
    fun exposesRequiredMobileDimensions() {
        assertEquals(26.dp, UiTokens.Sizes.pillMinHeight)
        assertEquals(48.dp, UiTokens.Sizes.touchTarget)
        assertEquals(58.dp, UiTokens.Sizes.appBarHeight)
        assertEquals(66.dp, UiTokens.Sizes.tabBarHeight)
        assertEquals(600.dp, UiTokens.Sizes.readerMaxMeasure)
        assertTrue(UiTokens.Sizes.touchTarget.value >= 48f)
        assertTrue(UiTokens.Sizes.segmentedItemMinHeight.value >= 44f)
    }

    @Test
    fun materialThemeUsesStrictThreeSizeBodyScaleAndTabularNums() {
        assertEquals(UiTokens.Colors.primary, V10LightColorScheme.primary)
        assertEquals(UiTokens.Colors.background, V10LightColorScheme.background)
        assertEquals(UiTokens.Colors.text, V10LightColorScheme.onBackground)
        assertEquals(UiTokens.Typography.font18, V10Typography.titleMedium.fontSize)
        assertEquals(UiTokens.Typography.font15, V10Typography.bodyMedium.fontSize)
        assertEquals(UiTokens.Typography.font16, V10Typography.bodyLarge.fontSize)
        val allStyles = listOf(
            V10Typography.displayLarge,
            V10Typography.displayMedium,
            V10Typography.displaySmall,
            V10Typography.headlineLarge,
            V10Typography.headlineMedium,
            V10Typography.headlineSmall,
            V10Typography.titleLarge,
            V10Typography.titleMedium,
            V10Typography.titleSmall,
            V10Typography.bodyLarge,
            V10Typography.bodyMedium,
            V10Typography.bodySmall,
            V10Typography.labelLarge,
            V10Typography.labelMedium,
            V10Typography.labelSmall,
        )
        allStyles.forEach { style ->
            assertTrue(style.fontSize >= 13.sp, "Expected >= 13.sp but got ${style.fontSize}")
        }
        assertEquals("tnum", V10Typography.labelMedium.tabularNums().fontFeatureSettings)
        assertEquals(RoundedCornerShape(UiTokens.Radius.card), V10Shapes.large)
    }
}
