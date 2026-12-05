package org.example.front.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import org.example.front.ui.theme.UiTokens

enum class AppButtonVariant {
    PRIMARY,
    SECONDARY,
    SOFT,
    TEXT,
    DANGER,
}

internal object AppButtonContract {
    val minHeight = UiTokens.Sizes.touchTarget
    val minTouchTarget = UiTokens.Sizes.touchTarget
}

private data class AppButtonPalette(
    val container: Color,
    val content: Color,
    val border: Color?,
)

private fun paletteFor(variant: AppButtonVariant): AppButtonPalette = when (variant) {
    AppButtonVariant.PRIMARY -> AppButtonPalette(
        container = UiTokens.Colors.primary,
        content = UiTokens.Colors.onPrimary,
        border = UiTokens.Colors.primary,
    )

    AppButtonVariant.SECONDARY -> AppButtonPalette(
        container = UiTokens.Colors.background,
        content = UiTokens.Colors.primaryStrong,
        border = UiTokens.Colors.borderStrong,
    )

    AppButtonVariant.SOFT -> AppButtonPalette(
        container = UiTokens.Colors.primarySoft,
        content = UiTokens.Colors.primaryStrong,
        border = UiTokens.Colors.primarySoft,
    )

    AppButtonVariant.TEXT -> AppButtonPalette(
        container = Color.Transparent,
        content = UiTokens.Colors.primaryStrong,
        border = null,
    )

    AppButtonVariant.DANGER -> AppButtonPalette(
        container = UiTokens.Colors.error,
        content = UiTokens.Colors.onPrimary,
        border = UiTokens.Colors.error,
    )
}

/**
 * Reusable four-level app action.
 *
 * Every variant keeps a 48dp minimum height, including the light text variant,
 * so touch accessibility is independent of visual hierarchy.
 */
@Composable
fun AppButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: AppButtonVariant = AppButtonVariant.PRIMARY,
    enabled: Boolean = true,
    leadingIcon: (@Composable () -> Unit)? = null,
) {
    val palette = paletteFor(variant)
    val disabledContainer = if (variant == AppButtonVariant.TEXT) {
        Color.Transparent
    } else {
        palette.container.copy(alpha = UiTokens.Alpha.disabled)
    }
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = AppButtonContract.minHeight),
        enabled = enabled,
        shape = RoundedCornerShape(UiTokens.Radius.control),
        colors = ButtonDefaults.buttonColors(
            containerColor = palette.container,
            contentColor = palette.content,
            disabledContainerColor = disabledContainer,
            disabledContentColor = palette.content.copy(alpha = UiTokens.Alpha.disabled),
        ),
        border = palette.border?.let { borderColor ->
            BorderStroke(
                width = UiTokens.Sizes.hairline,
                color = borderColor,
            )
        },
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space18,
            vertical = UiTokens.Spacing.space10,
        ),
    ) {
        leadingIcon?.let {
            it()
            Spacer(modifier = Modifier.width(UiTokens.Spacing.space8))
        }
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
        )
    }
}
