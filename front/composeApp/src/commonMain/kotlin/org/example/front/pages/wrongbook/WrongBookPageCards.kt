package org.example.front.pages.wrongbook

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.LearningUiStyle

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecordCard(
    item: WrongBookItem,
    expanded: Boolean,
    pending: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelected: () -> Unit,
    onLongSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit,
    onOpenEditor: () -> Unit,
    onPriorityDown: () -> Unit,
    onPriorityUp: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.94f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = LearningUiStyle.lowElevation)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LearningUiStyle.cardInnerPadding)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LearningUiStyle.buttonCorner))
                        .combinedClickable(
                            onClick = {
                                if (selectionMode) onToggleSelected() else onToggleExpand()
                            },
                            onLongClick = onLongSelect
                        )
                        .padding(4.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetaChip(text = "P${item.priority.coerceIn(1, 4)}")
                        MetaChip(text = compactTime(item.updatedAt), highlighted = false)
                        parseKnowledgeTags(item.knowledgeTag).take(2).forEach { tag ->
                            MetaChip(text = tag, highlighted = false)
                        }
                    }
                    Text(
                        item.questionText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (selectionMode) {
                            "多选模式：点击勾选"
                        } else if (expanded) {
                            "点击收起详情"
                        } else {
                            "点击展开详情"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AnimatedVisibility(
                    visible = expanded && !selectionMode,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                        Text("你的答案：${item.wrongAnswer}", color = MaterialTheme.colorScheme.error)
                        Text("正确答案：${item.correctAnswer}", color = MaterialTheme.colorScheme.primary)

                        Row(horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                            OutlinedButton(
                                onClick = onPriorityDown,
                                enabled = !pending && item.priority > 1,
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) { Text("优先级-") }
                            OutlinedButton(
                                onClick = onPriorityUp,
                                enabled = !pending && item.priority < 4,
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) { Text("优先级+") }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = onOpenEditor,
                                enabled = !pending,
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) { Text("编辑知识点") }
                            Button(
                                onClick = onDelete,
                                enabled = !pending,
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) { Text("删除错题") }
                            if (pending) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                }
            }

            SelectionMarker(
                visible = selectionMode,
                selected = selected,
                modifier = Modifier.align(Alignment.TopEnd)
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun RecommendationCard(
    item: RecommendationItem,
    expanded: Boolean,
    pending: Boolean,
    selectionMode: Boolean,
    selected: Boolean,
    onToggleSelected: () -> Unit,
    onLongSelect: () -> Unit,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit
) {
    var showAnswer by rememberSaveable(item.id) { mutableStateOf(false) }
    LaunchedEffect(expanded, item.id) {
        if (!expanded) {
            showAnswer = false
        }
    }

    val hasAnswer = !item.answerText.isNullOrBlank()

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .animateContentSize(),
        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.94f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = LearningUiStyle.lowElevation)
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LearningUiStyle.cardInnerPadding)
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(LearningUiStyle.buttonCorner))
                        .combinedClickable(
                            onClick = {
                                if (selectionMode) onToggleSelected() else onToggleExpand()
                            },
                            onLongClick = onLongSelect
                        )
                        .padding(4.dp)
                ) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MetaChip(text = "P${item.priority.coerceIn(1, 4)}")
                        MetaChip(text = item.knowledgeTag, highlighted = false)
                        MetaChip(text = compactTime(item.createdAt), highlighted = false)
                    }
                    Text(
                        item.questionText,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        if (selectionMode) {
                            "多选模式：点击勾选"
                        } else if (expanded) {
                            "点击收起详情"
                        } else {
                            "点击展开详情"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                AnimatedVisibility(
                    visible = expanded && !selectionMode,
                    enter = expandVertically() + fadeIn(),
                    exit = shrinkVertically() + fadeOut()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                        Text("题目：${item.questionText}")
                        Text("推荐原因：${item.reason}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = { showAnswer = !showAnswer },
                                enabled = hasAnswer,
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) {
                                Text(if (showAnswer) "隐藏答案" else "显示答案")
                            }
                            Button(
                                onClick = onDelete,
                                enabled = !pending,
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) { Text("删除推荐题") }
                            if (pending) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            }
                        }
                        if (showAnswer) {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(
                                        alpha = 0.96f
                                    )
                                ),
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) {
                                Text(
                                    text = "参考答案：${item.answerText.orEmpty()}",
                                    modifier = Modifier.padding(
                                        horizontal = LearningUiStyle.cardInnerPadding,
                                        vertical = LearningUiStyle.sectionSpacing
                                    ),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                            }
                        } else if (!hasAnswer) {
                            Text(
                                text = "答案暂未返回，请稍后重试生成",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            SelectionMarker(
                visible = selectionMode,
                selected = selected,
                modifier = Modifier.align(Alignment.TopEnd)
            )
        }
    }
}

@Composable
private fun SelectionMarker(
    visible: Boolean,
    selected: Boolean,
    modifier: Modifier = Modifier
) {
    if (!visible) return

    Box(
        modifier = modifier
            .size(24.dp)
            .clip(CircleShape)
            .background(
                if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface
            )
            .border(
                width = 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        if (selected) {
            Text(
                text = "√",
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}

@Composable
private fun MetaChip(
    text: String,
    highlighted: Boolean = true
) {
    Card(
        shape = RoundedCornerShape(LearningUiStyle.chipCorner),
        colors = CardDefaults.cardColors(
            containerColor = if (highlighted) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.74f)
            } else {
                MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f)
            }
        )
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) {
                MaterialTheme.colorScheme.onPrimaryContainer
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
    }
}

@Composable
internal fun EditRecordDialog(
    item: WrongBookItem,
    tag: String,
    priority: Int,
    pending: Boolean,
    onTagChange: (String) -> Unit,
    onPriorityChange: (Int) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("编辑错题") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                Text(text = item.questionText, maxLines = 2, overflow = TextOverflow.Ellipsis)
                OutlinedTextField(
                    value = tag,
                    onValueChange = onTagChange,
                    label = { Text("知识点（可多个，逗号分隔）") }
                )
                Text("优先级：$priority")
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (1..4).forEach { level ->
                        if (priority == level) {
                            Button(
                                onClick = { onPriorityChange(level) },
                                modifier = Modifier.height(32.dp),
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) {
                                Text(level.toString())
                            }
                        } else {
                            OutlinedButton(
                                onClick = { onPriorityChange(level) },
                                modifier = Modifier.height(32.dp),
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) {
                                Text(level.toString())
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !pending,
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) {
                if (pending) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                } else {
                    Text("保存")
                }
            }
        },
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                enabled = !pending,
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) {
                Text("取消")
            }
        }
    )
}
