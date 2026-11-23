package org.example.front.pages.wrongbook

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.V10Pill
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
    AlertDialog(
        onDismissRequest = {
            if (!pending) onDismiss()
        },
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space4)) {
                Text(
                    text = "编辑错题",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    text = item.questionText,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.hint,
                    maxLines = 2,
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16)) {
                OutlinedTextField(
                    value = tag,
                    onValueChange = onTagChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("知识点标签") },
                    singleLine = true,
                    enabled = !pending,
                    shape = RoundedCornerShape(UiTokens.Radius.control),
                )
                Text(
                    text = "优先级",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.textSecondary,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
                    WrongBookPriorityRange.forEach { value ->
                        V10Pill(
                            text = "P$value",
                            modifier = Modifier.clickable(enabled = !pending) {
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
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = !pending,
            ) {
                Text(if (pending) "保存中…" else "保存")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !pending,
            ) {
                Text("取消")
            }
        },
    )
}
