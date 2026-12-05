package org.example.front.pages.recite

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_close
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10BottomSheet
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10IconButton
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.v10InputColors
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens
import org.example.front.ui.theme.tabularNums

@Composable
internal fun ReciteFullTextSheet(
    article: ReciteArticle?,
    onDismiss: () -> Unit,
) {
    val content = article?.content.orEmpty()
    val title = article?.title?.takeIf { it.isNotBlank() } ?: "全文查看"
    val subtitle = buildString {
        article?.sourceLabel?.takeIf { it.isNotBlank() }?.let {
            append(it)
            append(" · ")
        }
        append("共 ${content.length} 字")
    }

    V10BottomSheet(
        title = title,
        subtitle = subtitle,
        onDismiss = onDismiss,
    ) {
        V10HorizontalDivider()
        Text(
            text = content.ifBlank { "暂无正文内容" },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            style = MaterialTheme.typography.bodyLarge.copy(
                fontFamily = UiTokens.Typography.readingSerif,
                lineHeight = UiTokens.Typography.line30,
            ),
            color = UiTokens.Colors.readerText,
        )
        V10PrimaryButton(
            text = "收起全文",
            onClick = onDismiss,
            variant = AppButtonVariant.SECONDARY,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
internal fun ReciteArticleEditorOverlay(
    isEditing: Boolean,
    title: String,
    content: String,
    error: String?,
    isMutating: Boolean,
    onTitleChange: (String) -> Unit,
    onContentChange: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val segmentCount = remember(content) {
        if (content.isBlank()) 0 else splitIntoSegments(content).size
    }
    val canSubmit = title.trim().isNotBlank() && content.trim().isNotBlank() && !isMutating

    Dialog(
        onDismissRequest = { if (!isMutating) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding(),
        ) {
            V10AppBar(
                title = if (isEditing) "编辑背诵文章" else "新建背诵文章",
                subtitle = if (isEditing) "修改后自动重新切分段落" else "录入后支持分段记忆与实时语音比对",
                navigationIcon = Res.drawable.ic_v10_back,
                navigationDescription = "返回",
                onNavigationClick = { if (!isMutating) onDismiss() },
            )

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentPadding = PaddingValues(
                    start = UiTokens.Spacing.pageHorizontal,
                    top = UiTokens.Spacing.space16,
                    end = UiTokens.Spacing.pageHorizontal,
                    bottom = UiTokens.Spacing.space24,
                ),
                verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space16),
            ) {
                if (!error.isNullOrBlank()) {
                    item {
                        V10Card(
                            color = UiTokens.Colors.errorSoft,
                            borderColor = UiTokens.Colors.error.copy(alpha = 0.28f),
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Text(
                                text = error,
                                style = MaterialTheme.typography.bodySmall,
                                color = UiTokens.Colors.error,
                            )
                        }
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "文章标题",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = "必填",
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.memorize,
                                )
                            }
                            OutlinedTextField(
                                value = title,
                                onValueChange = { if (it.length <= 80) onTitleChange(it) },
                                modifier = Modifier.fillMaxWidth(),
                                enabled = !isMutating,
                                singleLine = true,
                                label = { Text("输入标题") },
                                placeholder = { Text("例如：《岳阳楼记》节选 / 政治核心考点") },
                                trailingIcon = if (title.isNotEmpty() && !isMutating) {
                                    {
                                        V10IconButton(
                                            icon = Res.drawable.ic_v10_close,
                                            contentDescription = "清空标题",
                                            onClick = { onTitleChange("") },
                                        )
                                    }
                                } else {
                                    null
                                },
                                supportingText = {
                                    Text(
                                        text = "${title.length} / 80",
                                        style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    )
                                },
                                shape = RoundedCornerShape(UiTokens.Radius.input),
                                colors = v10InputColors(),
                            )
                        }
                    }
                }

                item {
                    V10Card(
                        color = UiTokens.Colors.surface,
                        borderColor = UiTokens.Colors.border,
                        contentPadding = PaddingValues(UiTokens.Spacing.space16),
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "背诵原文",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                Text(
                                    text = if (segmentCount > 0) "${content.length} 字 · 约 $segmentCount 段" else "${content.length} 字",
                                    style = MaterialTheme.typography.labelSmall.tabularNums(),
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.primaryStrong,
                                )
                            }
                            OutlinedTextField(
                                value = content,
                                onValueChange = onContentChange,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 220.dp),
                                enabled = !isMutating,
                                label = { Text("粘贴或输入需要背诵的文本") },
                                placeholder = { Text("支持中文诗文、英语段落或专业课定义，标点处将自动分段…") },
                                minLines = 8,
                                maxLines = 18,
                                shape = RoundedCornerShape(UiTokens.Radius.input),
                                colors = v10InputColors(),
                            )
                        }
                    }
                }
            }

            FooterDock {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                ) {
                    V10PrimaryButton(
                        text = "取消",
                        onClick = onDismiss,
                        enabled = !isMutating,
                        variant = AppButtonVariant.SECONDARY,
                        modifier = Modifier.weight(1f),
                    )
                    V10PrimaryButton(
                        text = when {
                            isMutating -> "保存中…"
                            isEditing -> "保存修改"
                            else -> "保存文章"
                        },
                        onClick = onConfirm,
                        enabled = canSubmit,
                        variant = AppButtonVariant.PRIMARY,
                        modifier = Modifier.weight(1.6f),
                    )
                }
            }
        }
    }
}
