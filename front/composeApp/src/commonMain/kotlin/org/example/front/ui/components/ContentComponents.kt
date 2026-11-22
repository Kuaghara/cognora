package org.example.front.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import org.example.front.ui.theme.UiTokens

/**
 * White bordered content group. Shadows are reserved for floating layers.
 */
@Composable
fun SectionCard(
    modifier: Modifier = Modifier,
    title: String? = null,
    supportingText: String? = null,
    action: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(UiTokens.Radius.card),
        color = UiTokens.Colors.background,
        contentColor = UiTokens.Colors.text,
        border = BorderStroke(
            width = UiTokens.Sizes.hairline,
            color = UiTokens.Colors.border,
        ),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Column(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.cardHorizontal,
                vertical = UiTokens.Spacing.cardVertical,
            ),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        ) {
            if (title != null || supportingText != null || action != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        title?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.titleSmall,
                                color = UiTokens.Colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        supportingText?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.hint,
                            )
                        }
                    }
                    action?.let {
                        Spacer(modifier = Modifier.width(UiTokens.Spacing.space12))
                        it()
                    }
                }
            }

            content()
        }
    }
}

/**
 * Full-width empty state with a semantic icon surface and optional next action.
 */
@Composable
fun EmptyState(
    title: String,
    description: String,
    modifier: Modifier = Modifier,
    icon: (@Composable () -> Unit)? = null,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(
                horizontal = UiTokens.Spacing.cardHorizontal,
                vertical = UiTokens.Spacing.space32,
            ),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
    ) {
        icon?.let {
            Box(
                modifier = Modifier
                    .size(UiTokens.Sizes.emptyIcon)
                    .background(
                        color = UiTokens.Colors.primarySoft,
                        shape = CircleShape,
                    ),
                contentAlignment = Alignment.Center,
            ) {
                it()
            }
        }

        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = UiTokens.Colors.text,
            textAlign = TextAlign.Center,
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
            textAlign = TextAlign.Center,
        )

        if (actionLabel != null && onAction != null) {
            AppButton(
                text = actionLabel,
                onClick = onAction,
                variant = AppButtonVariant.SECONDARY,
            )
        }
    }
}