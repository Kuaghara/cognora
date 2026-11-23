package org.example.front.pages.wrongbook

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_v10_back
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.components.FooterDock
import org.example.front.ui.theme.UiTokens

@Composable
internal fun ManualAddRecordOverlay(
    form: WrongBookCreateFormState,
    onQuestionChange: (String) -> Unit,
    onWrongAnswerChange: (String) -> Unit,
    onCorrectAnswerChange: (String) -> Unit,
    onKnowledgeTagChange: (String) -> Unit,
    onPriorityChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val isSubmitting = form.isSubmitting
    val canDismiss = !isSubmitting

    Dialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(UiTokens.Colors.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            V10AppBar(
                title = "手工新增错题",
                subtitle = "题干、作答与正确答案",
                navigationIcon = Res.drawable.ic_v10_back,
                navigationDescription = "取消新增",
                onNavigationClick = { if (canDismiss) onDismiss() },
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
                item {
                    V10Card(
                        color = UiTokens.Colors.infoSoft,
                        borderColor = UiTokens.Colors.info.copy(alpha = 0.24f),
                        contentPadding = PaddingValues(UiTokens.Spacing.space14),
                    ) {
                        Text(
                            text = "只会保存一道错题，不会触发 AI 判题。题目和正确答案可稍后在错题本中继续完善。",
                            style = MaterialTheme.typography.bodySmall,
                            color = UiTokens.Colors.info,
                        )
                    }
                }

                form.submitError?.takeIf { it.isNotBlank() }?.let { message ->
                    item {
                        V10Card(
                            color = UiTokens.Colors.errorSoft,
                            borderColor = UiTokens.Colors.error.copy(alpha = 0.24f),
                            contentPadding = PaddingValues(UiTokens.Spacing.space14),
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(
                                UiTokens.Spacing.space4
                            )) {
                                Text(
                                    text = "新增失败",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.error,
                                )
                                Text(
                                    text = "$message。可使用当前表单直接重试，不会重复创建。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.textSecondary,
                                )
                            }
                        }
                    }
                }

                item {
                    OutlinedTextField(
                        value = form.questionText,
                        onValueChange = onQuestionChange,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSubmitting,
                        isError = form.errors.questionText != null,
                        label = { Text("题目内容 *") },
                        placeholder = { Text("例如：求矩阵 A 的特征值") },
                        supportingText = {
                            Text(
                                form.errors.questionText
                                    ?: "${form.questionText.length} / $WRONG_BOOK_TEXT_MAX_LENGTH"
                            )
                        },
                        minLines = 4,
                        maxLines = 8,
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                    )
                }

                item {
                    OutlinedTextField(
                        value = form.wrongAnswer,
                        onValueChange = onWrongAnswerChange,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSubmitting,
                        isError = form.errors.wrongAnswer != null,
                        label = { Text("我的错误答案") },
                        placeholder = { Text("可选，记录当时的思路或答案") },
                        supportingText = form.errors.wrongAnswer?.let { error ->
                            { Text(error) }
                        },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                    )
                }

                item {
                    OutlinedTextField(
                        value = form.correctAnswer,
                        onValueChange = onCorrectAnswerChange,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSubmitting,
                        isError = form.errors.correctAnswer != null,
                        label = { Text("正确答案 / 思路") },
                        placeholder = { Text("可选，保存标准答案或关键步骤") },
                        supportingText = form.errors.correctAnswer?.let { error ->
                            { Text(error) }
                        },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                    )
                }

                item {
                    OutlinedTextField(
                        value = form.knowledgeTag,
                        onValueChange = onKnowledgeTagChange,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !isSubmitting,
                        isError = form.errors.knowledgeTag != null,
                        label = { Text("知识点") },
                        placeholder = { Text("留空将保存为“未分类”") },
                        supportingText = form.errors.knowledgeTag?.let { error ->
                            { Text(error) }
                        },
                        singleLine = true,
                        shape = RoundedCornerShape(UiTokens.Radius.control),
                    )
                }

                item {
                    V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
                        Column(verticalArrangement = Arrangement.spacedBy(
                            UiTokens.Spacing.space10
                        )) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(
                                    UiTokens.Spacing.space2
                                )) {
                                    Text(
                                        text = "复习优先级",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = UiTokens.Colors.text,
                                    )
                                    Text(
                                        text = "P1 最低，P5 最高",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = UiTokens.Colors.hint,
                                    )
                                }
                                V10Pill(
                                    text = "P${form.priority}",
                                    foreground = UiTokens.Colors.primaryStrong,
                                    background = UiTokens.Colors.primarySoft,
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(
                                    UiTokens.Spacing.space6
                                ),
                            ) {
                                WrongBookPriorityRange.forEach { value ->
                                    V10Pill(
                                        text = "P$value",
                                        modifier = Modifier
                                            .weight(1f)
                                            .clickable(enabled = !isSubmitting) {
                                                onPriorityChange(value)
                                            },
                                        foreground = if (form.priority == value) {
                                            UiTokens.Colors.onPrimary
                                        } else {
                                            UiTokens.Colors.primaryStrong
                                        },
                                        background = if (form.priority == value) {
                                            UiTokens.Colors.primary
                                        } else {
                                            UiTokens.Colors.primarySoft
                                        },
                                    )
                                }
                            }
                            form.errors.priority?.let { error ->
                                Text(
                                    text = error,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.error,
                                )
                            }
                        }
                    }
                }
            }

            FooterDock {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    V10PrimaryButton(
                        text = "取消",
                        onClick = onDismiss,
                        enabled = canDismiss,
                        modifier = Modifier.weight(0.7f),
                        variant = AppButtonVariant.SECONDARY,
                    )
                    V10PrimaryButton(
                        text = if (isSubmitting) "保存中…" else "保存错题",
                        onClick = onConfirm,
                        enabled = !isSubmitting,
                        modifier = Modifier.weight(1f),
                    )
                    if (isSubmitting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = UiTokens.Colors.primary,
                        )
                    }
                }
            }
        }
    }
}