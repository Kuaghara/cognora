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
    fun mapsV10ColorsAndTypography() {
        assertEquals(Color(0xFF166C5B), UiTokens.Colors.primary)
        assertEquals(Color(0xFFFFFFFF), UiTokens.Colors.background)
        assertEquals(Color(0xFF17231F), UiTokens.Colors.text)
        assertEquals(12.sp, UiTokens.Typography.font12)
        assertEquals(16.sp, UiTokens.Typography.font16)
        assertEquals(20.sp, UiTokens.Typography.font20)
        assertEquals(30.sp, UiTokens.Typography.font30)
    }

    @Test
    fun mapsV10SpacingRadiusAndMotion() {
        assertEquals(4.dp, UiTokens.Spacing.space4)
        assertEquals(18.dp, UiTokens.Spacing.pageHorizontal)
        assertEquals(14.dp, UiTokens.Radius.control)
        assertEquals(18.dp, UiTokens.Radius.card)
        assertEquals(22.dp, UiTokens.Radius.form)
        assertEquals(140.milliseconds, UiTokens.Motion.fastDuration)
        assertEquals(220.milliseconds, UiTokens.Motion.baseDuration)
    }

    @Test
    fun exposesRequiredMobileDimensions() {
        assertEquals(26.dp, UiTokens.Sizes.pillMinHeight)
        assertEquals(48.dp, UiTokens.Sizes.touchTarget)
        assertEquals(58.dp, UiTokens.Sizes.appBarHeight)
        assertEquals(66.dp, UiTokens.Sizes.tabBarHeight)
        assertTrue(UiTokens.Sizes.touchTarget.value >= 48f)
    }

    @Test
    fun materialThemeUsesV10Tokens() {
        assertEquals(UiTokens.Colors.primary, V10LightColorScheme.primary)
        assertEquals(UiTokens.Colors.background, V10LightColorScheme.background)
        assertEquals(UiTokens.Colors.text, V10LightColorScheme.onBackground)
        assertEquals(UiTokens.Typography.font16, V10Typography.bodyMedium.fontSize)
        assertEquals(RoundedCornerShape(UiTokens.Radius.card), V10Shapes.large)
    }
}