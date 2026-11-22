package org.example.front.pages.wrongbook

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.LearningUiStyle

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
    bottomContentPadding: Dp = LearningUiStyle.cardInnerPaddingLarge,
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
    onOpenEditor: (WrongBookItem) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomContentPadding),
        verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
    ) {
        if (showSearch) {
            item {
                OutlinedTextField(
                    modifier = Modifier.fillMaxWidth(),
                    value = searchQuery,
                    onValueChange = onSearchQueryChange,
                    singleLine = true,
                    shape = RoundedCornerShape(LearningUiStyle.chipCorner),
                    placeholder = {
                        Text(
                            if (currentTab == WrongBookTab.Records) {
                                "搜索题目/知识点/答案"
                            } else {
                                "搜索推荐题"
                            }
                        )
                    }
                )
            }
        }

        when (currentTab) {
            WrongBookTab.Records -> {
                item {
                    RecordControls(
                        sourceFilter = sourceFilter,
                        recordSort = recordSort,
                        onSourceFilterChange = onSourceFilterChange,
                        onRecordSortChange = onRecordSortChange
                    )
                }
                if (filteredRecords.isEmpty()) {
                    item { EmptyPanel(text = "暂无符合条件的错题") }
                } else {
                    items(filteredRecords, key = { it.id }) { item ->
                        RecordCard(
                            item = item,
                            expanded = !selectionMode && expandedRecordId == item.id,
                            pending = pendingRecordId == item.id,
                            selectionMode = selectionMode,
                            selected = item.id in selectedRecordIds,
                            onToggleSelected = { onToggleRecordSelected(item.id) },
                            onLongSelect = { onLongSelectRecord(item.id) },
                            onToggleExpand = { onToggleRecordExpand(item.id) },
                            onDelete = { onDeleteRecord(item) },
                            onOpenEditor = { onOpenEditor(item) },
                            onPriorityDown = { onQuickPriorityChange(item, item.priority - 1) },
                            onPriorityUp = { onQuickPriorityChange(item, item.priority + 1) }
                        )
                    }
                }
            }

            WrongBookTab.Recommendations -> {
                item {
                    RecommendationGeneratorPanel(
                        availableKnowledgeTags = availableKnowledgeTags,
                        selectedKnowledgeTags = selectedKnowledgeTags,
                        isGeneratingRecommendations = isGeneratingRecommendations,
                        onToggleKnowledgeTag = onToggleKnowledgeTag,
                        onGenerateRecommendations = onGenerateRecommendations,
                        onClearKnowledgeTagSelection = onClearKnowledgeTagSelection
                    )
                }
                if (filteredRecommendations.isEmpty()) {
                    item { EmptyPanel(text = "暂无推荐题目，请先选择知识点并生成") }
                } else {
                    items(filteredRecommendations, key = { it.id }) { item ->
                        RecommendationCard(
                            item = item,
                            expanded = !selectionMode && expandedRecommendationId == item.id,
                            answerVisible = item.id in visibleRecommendationAnswerIds,
                            pending = pendingRecommendationId == item.id,
                            selectionMode = selectionMode,
                            selected = item.id in selectedRecommendationIds,
                            onToggleSelected = { onToggleRecommendationSelected(item.id) },
                            onLongSelect = { onLongSelectRecommendation(item.id) },
                            onToggleExpand = { onToggleRecommendationExpand(item.id) },
                            onToggleAnswer = { onToggleRecommendationAnswer(item.id) },
                            onDelete = { onDeleteRecommendation(item) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecommendationGeneratorPanel(
    availableKnowledgeTags: List<String>,
    selectedKnowledgeTags: Set<String>,
    isGeneratingRecommendations: Boolean,
    onToggleKnowledgeTag: (String) -> Unit,
    onGenerateRecommendations: () -> Unit,
    onClearKnowledgeTagSelection: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.94f)
        ),
        elevation = CardDefaults.cardElevation(defaultElevation = LearningUiStyle.lowElevation)
    ) {
        Column(
            modifier = Modifier.padding(LearningUiStyle.cardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            Text("AI 自动推题", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)

            if (availableKnowledgeTags.isEmpty()) {
                Text("暂无可选知识点，请先积累一些错题记录", style = MaterialTheme.typography.bodySmall)
            } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
                    items(availableKnowledgeTags, key = { it }) { tag ->
                        val selected = tag in selectedKnowledgeTags
                        if (selected) {
                            FilledTonalButton(
                                onClick = { onToggleKnowledgeTag(tag) },
                                modifier = Modifier.height(LearningUiStyle.buttonHeight),
                                shape = RoundedCornerShape(LearningUiStyle.chipCorner)
                            ) { Text(tag) }
                        } else {
                            OutlinedButton(
                                onClick = { onToggleKnowledgeTag(tag) },
                                modifier = Modifier.height(LearningUiStyle.buttonHeight),
                                shape = RoundedCornerShape(LearningUiStyle.chipCorner)
                            ) { Text(tag) }
                        }
                    }
                }
            }

            Text("已选知识点：${selectedKnowledgeTags.size}", style = MaterialTheme.typography.bodyMedium)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
            ) {
                Button(
                    modifier = Modifier.weight(1f),
                    onClick = onGenerateRecommendations,
                    enabled = !isGeneratingRecommendations && selectedKnowledgeTags.isNotEmpty(),
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) {
                    if (isGeneratingRecommendations) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    } else {
                        Text("生成推荐题")
                    }
                }

                OutlinedButton(
                    modifier = Modifier.weight(1f),
                    onClick = onClearKnowledgeTagSelection,
                    enabled = !isGeneratingRecommendations && selectedKnowledgeTags.isNotEmpty(),
                    shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                ) {
                    Text("清空选择")
                }
            }
        }
    }
}

@Composable
private fun RecordControls(
    sourceFilter: WrongBookSourceFilter,
    recordSort: WrongBookRecordSort,
    onSourceFilterChange: (WrongBookSourceFilter) -> Unit,
    onRecordSortChange: (WrongBookRecordSort) -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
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
        Column(
            modifier = Modifier.padding(LearningUiStyle.cardInnerPadding),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            ChoiceRow(
                title = "来源",
                options = listOf(
                    "全部" to WrongBookSourceFilter.All,
                    "拍题" to WrongBookSourceFilter.Photo,
                    "背诵" to WrongBookSourceFilter.Recite
                ),
                selected = sourceFilter,
                onSelected = onSourceFilterChange
            )

            ChoiceRow(
                title = "排序",
                options = listOf(
                    "最近出错" to WrongBookRecordSort.UpdatedAtDesc,
                    "错误次数" to WrongBookRecordSort.ErrorCountDesc,
                    "优先级" to WrongBookRecordSort.PriorityDesc
                ),
                selected = recordSort,
                onSelected = onRecordSortChange
            )
        }
    }
}

@Composable
private fun <T> ChoiceRow(
    title: String,
    options: List<Pair<String, T>>,
    selected: T,
    onSelected: (T) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)) {
            options.forEach { (label, value) ->
                val selectedColor =
                    if (value == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                OutlinedButton(
                    onClick = { onSelected(value) },
                    modifier = Modifier.height(LearningUiStyle.buttonHeight),
                    shape = RoundedCornerShape(LearningUiStyle.chipCorner)
                ) {
                    Text(label, color = selectedColor)
                }
            }
        }
    }
}

@Composable
private fun EmptyPanel(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.95f)
        ),
        border = BorderStroke(
            width = 1.dp,
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.82f)
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 24.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(text = text, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
