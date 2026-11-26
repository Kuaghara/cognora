package org.example.front.pages.wrongbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_close
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.V10BottomSheet
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.v10InputColors
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

@Composable
internal fun EditRecordDialog(
    item: WrongBookItem,
    tag: String,
    priority: Int,
    pending: Boolean,
    onTagChange: (String) -> Unit,
    onPriorityChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    V10BottomSheet(
        title = "编辑错题属性",
        subtitle = "调整知识点归类与复习优先级",
        dismissEnabled = !pending,
        onDismiss = onDismiss,
    ) {
        V10Card(
            color = UiTokens.Colors.surface,
            borderColor = UiTokens.Colors.border,
            contentPadding = PaddingValues(UiTokens.Spacing.space14),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                Text(
                    text = "关联题目",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
                Text(
                    text = item.questionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.textSecondary,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        OutlinedTextField(
            value = tag,
            onValueChange = onTagChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text("知识点标签") },
            placeholder = { Text("例如：二次函数 / 线性代数") },
            trailingIcon = if (tag.isNotEmpty() && !pending) {
                {
                    V10IconButton(
                        icon = Res.drawable.ic_v10_close,
                        contentDescription = "清空标签",
                        onClick = { onTagChange("") },
                    )
                }
            } else {
                null
            },
            singleLine = true,
            enabled = !pending,
            shape = RoundedCornerShape(UiTokens.Radius.input),
            colors = v10InputColors(),
        )

        V10Card(
            color = UiTokens.Colors.surface,
            borderColor = UiTokens.Colors.border,
            contentPadding = PaddingValues(UiTokens.Spacing.space14),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
                        Text(
                            text = "复习优先级",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.text,
                        )
                        Text(
                            text = "P1 最低，P5 最高",
                            style = MaterialTheme.typography.labelSmall,
                            color = UiTokens.Colors.hint,
                        )
                    }
                    V10Pill(
                        text = "P$priority",
                        foreground = UiTokens.Colors.primaryStrong,
                        background = UiTokens.Colors.primarySoft,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                ) {
                    WrongBookPriorityRange.forEach { value ->
                        V10Pill(
                            text = "P$value",
                            modifier = Modifier
                                .weight(1f)
                                .clickable(enabled = !pending) {
                                    onPriorityChange(value)
                                },
                            foreground = if (priority == value) {
                                UiTokens.Colors.onPrimary
                            } else {
                                UiTokens.Colors.primaryStrong
                            },
                            background = if (priority == value) {
                                UiTokens.Colors.primary
                            } else {
                                UiTokens.Colors.primarySoft
                            },
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            V10PrimaryButton(
                text = "取消",
                onClick = onDismiss,
                enabled = !pending,
                variant = AppButtonVariant.SECONDARY,
                modifier = Modifier.weight(1f),
            )
            V10PrimaryButton(
                text = if (pending) "保存中…" else "保存修改",
                onClick = onConfirm,
                enabled = !pending,
                variant = AppButtonVariant.PRIMARY,
                modifier = Modifier.weight(1.5f),
            )
        }
    }
}
