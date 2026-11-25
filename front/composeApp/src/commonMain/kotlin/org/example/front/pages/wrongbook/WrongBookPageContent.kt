package org.example.front.pages.wrongbook

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_checklist
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10HorizontalDivider
import org.example.front.pages.common.V10IconBadge
import org.example.front.pages.common.V10Pill
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.pages.common.V10SectionTitle
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens

@Composable
internal fun WrongBookScrollableContent(
    showSearch: Boolean,
    currentTab: WrongBookTab,
    searchQuery: String,
    sourceFilter: WrongBookSourceFilter,
    recordSort: WrongBookRecordSort,
    filteredRecords: List<WrongBookItem>,
    filteredRecommendations: List<RecommendationItem>,
    availableKnowledgeTags: List<String>,
    selectedKnowledgeTags: Set<String>,
    isGeneratingRecommendations: Boolean,
    pendingRecordId: Long?,
    pendingRecommendationId: Long?,
    expandedRecordId: Long?,
    expandedRecommendationId: Long?,
    visibleRecommendationAnswerIds: Set<Long>,
    selectedRecordIds: Set<Long>,
    selectedRecommendationIds: Set<Long>,
    selectionMode: Boolean,
    bottomContentPadding: Dp,
    onSearchQueryChange: (String) -> Unit,
    onSourceFilterChange: (WrongBookSourceFilter) -> Unit,
    onRecordSortChange: (WrongBookRecordSort) -> Unit,
    onToggleKnowledgeTag: (String) -> Unit,
    onGenerateRecommendations: () -> Unit,
    onClearKnowledgeTagSelection: () -> Unit,
    onLongSelectRecord: (Long) -> Unit,
    onLongSelectRecommendation: (Long) -> Unit,
    onToggleRecordSelected: (Long) -> Unit,
    onToggleRecommendationSelected: (Long) -> Unit,
    onToggleRecordExpand: (Long) -> Unit,
    onToggleRecommendationExpand: (Long) -> Unit,
    onToggleRecommendationAnswer: (Long) -> Unit,
    onDeleteRecord: (WrongBookItem) -> Unit,
    onDeleteRecommendation: (RecommendationItem) -> Unit,
    onQuickPriorityChange: (WrongBookItem, Int) -> Unit,
    onOpenEditor: (WrongBookItem) -> Unit,
    onOpenCreate: () -> Unit,
) {
    var showManualAddTip by rememberSaveable { mutableStateOf(true) }
    LaunchedEffect(showManualAddTip) {
        if (showManualAddTip) {
            delay(6_000)
            showManualAddTip = false
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            top = UiTokens.Spacing.space12,
            bottom = bottomContentPadding,
        ),
        verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space14),
    ) {
        if (showSearch) {
            item {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    shape = RoundedCornerShape(UiTokens.Radius.pill),
                    placeholder = {
                        Text(
                            if (currentTab == WrongBookTab.Records) {
                                "搜索题目、知识点或答案"
                            } else {
                                "搜索推荐题"
                            }
                        )
                    },
                )
            }
        }

        when (currentTab) {
            WrongBookTab.Records -> {
                item {
                    RecordFilters(
                        sourceFilter = sourceFilter,
                        recordSort = recordSort,
                        onSourceFilterChange = onSourceFilterChange,
                        onRecordSortChange = onRecordSortChange,
                    )
                }
                item {
                    AnimatedVisibility(
                        visible = showManualAddTip,
                        enter = fadeIn(),
                        exit = shrinkVertically() + fadeOut(),
                    ) {
                        ManualAddTipBanner(
                            onOpenCreate = {
                                showManualAddTip = false
                                onOpenCreate()
                            },
                            onDismiss = { showManualAddTip = false },
                        )
                    }
                }
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "错题",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = UiTokens.Colors.text,
                            )
                            Text(
                                text = "${filteredRecords.size} 道",
                                style = MaterialTheme.typography.labelMedium,
                                color = UiTokens.Colors.hint,
                            )
                        }
                        Text(
                            text = "+ 手工新增",
                            modifier = Modifier
                                .clickable(onClick = onOpenCreate)
                                .padding(
                                    horizontal = UiTokens.Spacing.space6,
                                    vertical = UiTokens.Spacing.space4,
                                ),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = UiTokens.Colors.primaryStrong,
                        )
                    }
                }
                if (filteredRecords.isEmpty()) {
                    item {
                        EmptyState(
                            text = "暂无符合条件的错题",
                            onCreate = onOpenCreate,
                        )
                    }
                } else {
                    items(filteredRecords, key = { it.id }) { item ->
                        RecordV10Card(
                            item = item,
                            expanded = !selectionMode && expandedRecordId == item.id,
                            pending = pendingRecordId == item.id,
                            selected = item.id in selectedRecordIds,
                            selectionMode = selectionMode,
                            onToggleSelected = { onToggleRecordSelected(item.id) },
                            onBeginSelection = { onLongSelectRecord(item.id) },
                            onToggleExpand = { onToggleRecordExpand(item.id) },
                            onDelete = { onDeleteRecord(item) },
                            onOpenEditor = { onOpenEditor(item) },
                            onPriorityDown = {
                                onQuickPriorityChange(item, item.priority - 1)
                            },
                            onPriorityUp = {
                                onQuickPriorityChange(item, item.priority + 1)
                            },
                        )
                    }
                }
            }

            WrongBookTab.Recommendations -> {
                item {
                    V10Card(contentPadding = PaddingValues(UiTokens.Spacing.space16)) {
                        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "根据薄弱知识点生成",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = UiTokens.Colors.text,
                                )
                                V10Pill(
                                    text = "${selectedKnowledgeTags.size} 个知识点",
                                    foreground = UiTokens.Colors.info,
                                    background = UiTokens.Colors.infoSoft,
                                )
                            }
                            if (availableKnowledgeTags.isEmpty()) {
                                Text(
                                    text = "暂无可选知识点，请先积累一些错题记录。",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = UiTokens.Colors.hint,
                                )
                            } else {
                                LazyRow(
                                    horizontalArrangement = Arrangement.spacedBy(
                                        UiTokens.Spacing.space6
                                    )
                                ) {
                                    items(availableKnowledgeTags, key = { it }) { tag ->
                                        TagButton(
                                            text = tag,
                                            selected = tag in selectedKnowledgeTags,
                                            onClick = { onToggleKnowledgeTag(tag) },
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                            ) {
                                V10PrimaryButton(
                                    text = if (isGeneratingRecommendations) {
                                        "生成中…"
                                    } else {
                                        "生成推荐题"
                                    },
                                    onClick = onGenerateRecommendations,
                                    enabled = !isGeneratingRecommendations &&
                                        selectedKnowledgeTags.isNotEmpty(),
                                    modifier = Modifier.weight(1f),
                                )
                                V10PrimaryButton(
                                    text = "清空",
                                    onClick = onClearKnowledgeTagSelection,
                                    enabled = selectedKnowledgeTags.isNotEmpty() &&
                                        !isGeneratingRecommendations,
                                    modifier = Modifier.weight(0.55f),
                                    variant = AppButtonVariant.SECONDARY,
                                )
                            }
                            if (isGeneratingRecommendations) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(
                                        UiTokens.Spacing.space8
                                    ),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.heightIn(max = 16.dp),
                                        strokeWidth = 2.dp,
                                    )
                                    Text(
                                        text = "AI 正在生成并校验题目…",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = UiTokens.Colors.hint,
                                    )
                                }
                            }
                        }
                    }
                }
                item {
                    V10SectionTitle(
                        title = "推荐练习",
                        meta = "${filteredRecommendations.size} 道",
                    )
                }
                if (filteredRecommendations.isEmpty()) {
                    item {
                        EmptyState("暂无推荐题目，请先选择知识点并生成")
                    }
                } else {
                    items(filteredRecommendations, key = { it.id }) { item ->
                        RecommendationV10Card(
                            item = item,
                            expanded = !selectionMode && expandedRecommendationId == item.id,
                            answerVisible = item.id in visibleRecommendationAnswerIds,
                            pending = pendingRecommendationId == item.id,
                            selected = item.id in selectedRecommendationIds,
                            selectionMode = selectionMode,
                            onToggleSelected = {
                                onToggleRecommendationSelected(item.id)
                            },
                            onBeginSelection = {
                                onLongSelectRecommendation(item.id)
                            },
                            onToggleExpand = { onToggleRecommendationExpand(item.id) },
                            onToggleAnswer = { onToggleRecommendationAnswer(item.id) },
                            onDelete = { onDeleteRecommendation(item) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ManualAddTipBanner(
    onOpenCreate: () -> Unit,
    onDismiss: () -> Unit,
) {
    V10Card(
        color = UiTokens.Colors.infoSoft,
        borderColor = UiTokens.Colors.info.copy(alpha = 0.22f),
        contentPadding = PaddingValues(
            horizontal = UiTokens.Spacing.space12,
            vertical = UiTokens.Spacing.space8,
        ),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = "纸质练习或课堂例题也可手工录入",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.info,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "新增",
                modifier = Modifier
                    .clickable(onClick = onOpenCreate)
                    .padding(horizontal = UiTokens.Spacing.space6, vertical = UiTokens.Spacing.space2),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.primaryStrong,
            )
            Text(
                text = "×",
                modifier = Modifier
                    .clickable(onClick = onDismiss)
                    .padding(horizontal = UiTokens.Spacing.space4, vertical = UiTokens.Spacing.space2),
                style = MaterialTheme.typography.titleSmall,
                color = UiTokens.Colors.hint,
            )
        }
    }
}

@Composable
private fun RecordFilters(
    sourceFilter: WrongBookSourceFilter,
    recordSort: WrongBookRecordSort,
    onSourceFilterChange: (WrongBookSourceFilter) -> Unit,
    onRecordSortChange: (WrongBookRecordSort) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
            items(
                listOf(
                    "全部" to WrongBookSourceFilter.All,
                    "拍题" to WrongBookSourceFilter.Photo,
                    "背诵" to WrongBookSourceFilter.Recite,
                    "手工" to WrongBookSourceFilter.Manual,
                )
            ) { (label, value) ->
                TagButton(
                    text = label,
                    selected = sourceFilter == value,
                    onClick = { onSourceFilterChange(value) },
                )
            }
        }
        LazyRow(horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6)) {
            items(
                listOf(
                    "最近出错" to WrongBookRecordSort.UpdatedAtDesc,
                    "错误次数" to WrongBookRecordSort.ErrorCountDesc,
                    "优先级" to WrongBookRecordSort.PriorityDesc,
                )
            ) { (label, value) ->
                TagButton(
                    text = label,
                    selected = recordSort == value,
                    onClick = { onRecordSortChange(value) },
                )
            }
        }
    }
}

@Composable
private fun TagButton(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    V10PrimaryButton(
        text = text,
        onClick = onClick,
        variant = if (selected) AppButtonVariant.SOFT else AppButtonVariant.SECONDARY,
    )
}

@Composable
private fun RecordV10Card(
    item: WrongBookItem,
    expanded: Boolean,
    pending: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelected: () -> Unit,
    onBeginSelection: () -> Unit,
    onToggleExpand: () -> Unit,
    onDelete: () -> Unit,
    onOpenEditor: () -> Unit,
    onPriorityDown: () -> Unit,
    onPriorityUp: () -> Unit,
) {
    V10Card(
        color = if (selected) UiTokens.Colors.primarySoft else UiTokens.Colors.background,
        borderColor = if (selected) UiTokens.Colors.primary else UiTokens.Colors.border,
        onClick = if (selectionMode) onToggleSelected else onToggleExpand,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space6),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    V10Pill(
                        text = when {
                            item.sourceType.contains("recite", true) -> "背诵"
                            item.sourceType.contains("manual", true) -> "手工"
                            else -> "拍题"
                        },
                        foreground = UiTokens.Colors.info,
                        background = UiTokens.Colors.infoSoft,
                    )
                    V10Pill(
                        text = "待复习",
                        foreground = UiTokens.Colors.warning,
                        background = UiTokens.Colors.warningSoft,
                    )
                }
                Text(
                    text = "P${item.priority.coerceIn(WrongBookPriorityRange)} · 错 ${item.errorCount} 次",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
            Text(
                text = item.questionText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
                maxLines = if (expanded) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.knowledgeTag.ifBlank { "未标注知识点" },
                    style = MaterialTheme.typography.labelMedium,
                    color = UiTokens.Colors.primaryStrong,
                )
                Text(
                    text = if (expanded) "收起" else "查看",
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
            if (expanded && !selectionMode) {
                V10HorizontalDivider()
                DetailLine("我的问题", item.wrongAnswer)
                DetailLine("正确思路", item.correctAnswer)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = "优先级 -",
                        onClick = onPriorityDown,
                        modifier = Modifier.weight(1f),
                        enabled = !pending && item.priority > 1,
                        variant = AppButtonVariant.SECONDARY,
                    )
                    V10PrimaryButton(
                        text = "优先级 +",
                        onClick = onPriorityUp,
                        modifier = Modifier.weight(1f),
                        enabled = !pending && item.priority < WrongBookPriorityRange.last,
                        variant = AppButtonVariant.SECONDARY,
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = "选择",
                        onClick = onBeginSelection,
                        modifier = Modifier.weight(0.7f),
                        variant = AppButtonVariant.TEXT,
                    )
                    V10PrimaryButton(
                        text = "编辑标签",
                        onClick = onOpenEditor,
                        modifier = Modifier.weight(1f),
                        enabled = !pending,
                        variant = AppButtonVariant.SECONDARY,
                    )
                    V10PrimaryButton(
                        text = if (pending) "删除中…" else "删除",
                        onClick = onDelete,
                        modifier = Modifier.weight(0.8f),
                        enabled = !pending,
                        variant = AppButtonVariant.DANGER,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecommendationV10Card(
    item: RecommendationItem,
    expanded: Boolean,
    answerVisible: Boolean,
    pending: Boolean,
    selected: Boolean,
    selectionMode: Boolean,
    onToggleSelected: () -> Unit,
    onBeginSelection: () -> Unit,
    onToggleExpand: () -> Unit,
    onToggleAnswer: () -> Unit,
    onDelete: () -> Unit,
) {
    V10Card(
        color = if (selected) UiTokens.Colors.primarySoft else UiTokens.Colors.background,
        borderColor = if (selected) UiTokens.Colors.primary else UiTokens.Colors.border,
        onClick = if (selectionMode) onToggleSelected else onToggleExpand,
        contentPadding = PaddingValues(UiTokens.Spacing.space16),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space10)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                V10Pill(
                    text = if (item.priority >= 4) "高优先级" else "推荐",
                    foreground = if (item.priority >= 4) {
                        UiTokens.Colors.review
                    } else {
                        UiTokens.Colors.primaryStrong
                    },
                    background = if (item.priority >= 4) {
                        UiTokens.Colors.reviewSoft
                    } else {
                        UiTokens.Colors.primarySoft
                    },
                )
                Text(
                    text = item.knowledgeTag,
                    style = MaterialTheme.typography.labelSmall,
                    color = UiTokens.Colors.hint,
                )
            }
            Text(
                text = item.questionText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                color = UiTokens.Colors.text,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = item.reason,
                style = MaterialTheme.typography.bodySmall,
                color = UiTokens.Colors.hint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (expanded || answerVisible) {
                item.answerText?.takeIf { it.isNotBlank() }?.let {
                    V10HorizontalDivider()
                    Text(
                        text = "参考思路",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = UiTokens.Colors.primaryStrong,
                    )
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodySmall,
                        color = UiTokens.Colors.readerText,
                    )
                }
            }
            if (expanded && !selectionMode) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
                ) {
                    V10PrimaryButton(
                        text = if (answerVisible) "隐藏答案" else "查看答案",
                        onClick = onToggleAnswer,
                        modifier = Modifier.weight(1f),
                        variant = AppButtonVariant.SECONDARY,
                    )
                    V10PrimaryButton(
                        text = "选择",
                        onClick = onBeginSelection,
                        modifier = Modifier.weight(0.7f),
                        variant = AppButtonVariant.TEXT,
                    )
                    V10PrimaryButton(
                        text = if (pending) "删除中…" else "删除",
                        onClick = onDelete,
                        modifier = Modifier.weight(0.8f),
                        enabled = !pending,
                        variant = AppButtonVariant.DANGER,
                    )
                }
            }
        }
    }
}

@Composable
private fun DetailLine(title: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space2)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.hint,
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.textSecondary,
        )
    }
}

@Composable
private fun EmptyState(text: String, onCreate: (() -> Unit)? = null) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 360.dp)
            .padding(top = UiTokens.Spacing.space40),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(
            UiTokens.Spacing.space16,
            Alignment.CenterVertically,
        ),
    ) {
        V10IconBadge(
            icon = Res.drawable.ic_feature_checklist,
            contentDescription = null,
            size = 64.dp,
        )
        Text(
            text = text,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = UiTokens.Colors.text,
        )
        Text(
            text = "完成拍题或背诵检查后，相关错题会自动沉淀到这里。",
            style = MaterialTheme.typography.bodySmall,
            color = UiTokens.Colors.hint,
        )
        if (onCreate != null) {
            V10PrimaryButton(
                text = "手工新增错题",
                onClick = onCreate,
                variant = AppButtonVariant.PRIMARY,
            )
        }
    }
}
