package org.example.front.pages.wrongbook

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

@Composable
internal fun SelectionDeleteBar(
    selectedCount: Int,
    isDeleting: Boolean,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    V10Card(
        modifier = modifier.padding(UiTokens.Spacing.space8),
        borderColor = UiTokens.Colors.borderStrong,
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space14,
            vertical = UiTokens.Spacing.space10,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "已选 $selectedCount 项",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
            )
            V10PrimaryButton(
                text = "取消",
                onClick = onCancel,
                enabled = !isDeleting,
                variant = AppButtonVariant.SECONDARY,
            )
            V10PrimaryButton(
                text = if (isDeleting) "删除中…" else "删除",
                onClick = onDelete,
                enabled = !isDeleting,
                variant = AppButtonVariant.DANGER,
            )
        }
    }
}

@Composable
internal fun NoticeBar(text: String) {
    V10Card(
        color = UiTokens.Colors.infoSoft,
        borderColor = UiTokens.Colors.info.copy(alpha = 0.2f),
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space14,
            vertical = UiTokens.Spacing.space10,
        ),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.info,
        )
    }
}

@Composable
internal fun LoadingPane() {
    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
        ) {
            CircularProgressIndicator(
                modifier = Modifier.size(24.dp),
                strokeWidth = 2.dp,
                color = UiTokens.Colors.primary,
            )
            Text(
                text = "正在加载错题…",
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
            )
        }
    }
}

@Composable
internal fun ErrorPane(message: String, onRetry: () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(UiTokens.Spacing.pageHorizontal),
        contentAlignment = Alignment.Center,
    ) {
        V10Card(
            color = UiTokens.Colors.errorSoft,
            borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
            contentPadding = PaddingValues(UiTokens.Spacing.space18),
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                Text(
                    text = "错题加载失败",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = UiTokens.Colors.error,
                )
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = UiTokens.Colors.textSecondary,
                )
                V10PrimaryButton(
                    text = "重试",
                    onClick = onRetry,
                    modifier = Modifier.fillMaxWidth(),
                    variant = AppButtonVariant.SECONDARY,
                )
            }
        }
    }
}
