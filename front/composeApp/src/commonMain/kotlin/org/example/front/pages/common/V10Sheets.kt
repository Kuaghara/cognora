package org.example.front.pages.common

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_close
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

/**
 * Reusable V10 bottom sheet (24dp top corners, scrim backdrop, handle bar,
 * title/subtitle header, close button, and IME/navigation-bar insets).
 */
@Composable
fun V10BottomSheet(
    title: String,
    subtitle: String? = null,
    dismissEnabled: Boolean = true,
    onDismiss: () -> Unit,
    content: @Composable ColumnScope.() -> Unit,
) {
    Dialog(
        onDismissRequest = { if (dismissEnabled) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.shadowScrim)
                .clickable(enabled = dismissEnabled, onClick = onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .clickable(enabled = false, onClick = {}),
                shape = RoundedCornerShape(
                    topStart = UiTokens.Radius.sheet,
                    topEnd = UiTokens.Radius.sheet,
                ),
                color = UiTokens.Colors.background,
                shadowElevation = UiTokens.Elevation.modal,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .navigationBarsPadding()
                        .padding(
                            start = UiTokens.Spacing.pageHorizontal,
                            top = UiTokens.Spacing.space10,
                            end = UiTokens.Spacing.pageHorizontal,
                            bottom = UiTokens.Spacing.space20,
                        ),
                    verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = UiTokens.Spacing.space36, height = UiTokens.Spacing.space4)
                            .clip(CircleShape)
                            .background(UiTokens.Colors.borderStrong),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2),
                        ) {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                color = UiTokens.Colors.text,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            subtitle?.takeIf { it.isNotBlank() }?.let {
                                Text(
                                    text = it,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.hint,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        V10IconButton(
                            icon = Res.drawable.ic_v10_close,
                            contentDescription = "关闭",
                            enabled = dismissEnabled,
                            onClick = onDismiss,
                        )
                    }

                    content()
                }
            }
        }
    }
}

/**
 * Reusable V10 confirmation bottom sheet replacing stock M3 AlertDialog.
 */
@Composable
fun V10ConfirmSheet(
    title: String,
    message: String,
    confirmText: String,
    cancelText: String = "取消",
    isDestructive: Boolean = false,
    isConfirming: Boolean = false,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    V10BottomSheet(
        title = title,
        subtitle = if (isDestructive) "不可恢复操作，请再次确认" else null,
        dismissEnabled = !isConfirming,
        onDismiss = onDismiss,
    ) {
        V10Card(
            color = if (isDestructive) UiTokens.Colors.errorSoft else UiTokens.Colors.surface,
            borderColor = if (isDestructive) {
                UiTokens.Colors.error.copy(alpha = 0.28f)
            } else {
                UiTokens.Colors.border
            },
            contentPadding = PaddingValues(UiTokens.Spacing.space14),
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = if (isDestructive) UiTokens.Colors.error else UiTokens.Colors.textSecondary,
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            V10PrimaryButton(
                text = cancelText,
                onClick = onDismiss,
                enabled = !isConfirming,
                variant = AppButtonVariant.SECONDARY,
                modifier = Modifier.weight(1f),
            )
            V10PrimaryButton(
                text = if (isConfirming) "处理中…" else confirmText,
                onClick = onConfirm,
                enabled = !isConfirming,
                variant = if (isDestructive) AppButtonVariant.DANGER else AppButtonVariant.PRIMARY,
                modifier = Modifier.weight(1.3f),
            )
        }
    }
}

/**
 * Standard V10 OutlinedTextField color palette.
 */
@Composable
fun v10InputColors() = OutlinedTextFieldDefaults.colors(
    focusedTextColor = UiTokens.Colors.text,
    unfocusedTextColor = UiTokens.Colors.text,
    disabledTextColor = UiTokens.Colors.hint,
    focusedContainerColor = UiTokens.Colors.background,
    unfocusedContainerColor = UiTokens.Colors.background,
    disabledContainerColor = UiTokens.Colors.surfaceMuted,
    focusedBorderColor = UiTokens.Colors.primary,
    unfocusedBorderColor = UiTokens.Colors.borderStrong,
    errorBorderColor = UiTokens.Colors.error,
    focusedLabelColor = UiTokens.Colors.primaryStrong,
    unfocusedLabelColor = UiTokens.Colors.hint,
    errorLabelColor = UiTokens.Colors.error,
    focusedPlaceholderColor = UiTokens.Colors.hint,
    unfocusedPlaceholderColor = UiTokens.Colors.hint,
    cursorColor = UiTokens.Colors.primary,
    errorCursorColor = UiTokens.Colors.error,
)

@Composable
fun V10SelectableChip(
    text: String,
    selected: Boolean,
    enabled: Boolean = true,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier = modifier
            .defaultMinSize(minHeight = UiTokens.Sizes.iconButton)
            .clip(RoundedCornerShape(UiTokens.Radius.pill))
            .clickable(enabled = enabled, onClick = onClick),
        shape = RoundedCornerShape(UiTokens.Radius.pill),
        color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.background,
        border = BorderStroke(
            width = UiTokens.Sizes.hairline,
            color = if (selected) UiTokens.Colors.primary else UiTokens.Colors.borderStrong,
        ),
        shadowElevation = UiTokens.Elevation.none,
    ) {
        Box(
            modifier = Modifier.padding(
                horizontal = UiTokens.Spacing.space12,
                vertical = UiTokens.Spacing.space8,
            ),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) UiTokens.Colors.onPrimary else UiTokens.Colors.textSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
