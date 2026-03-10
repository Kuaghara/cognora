package org.example.front.pages.wrongbook

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.LearningUiStyle
import org.example.front.pages.common.learningNoticeCardColors
import org.example.front.pages.common.learningPrimaryCardColors
import org.example.front.pages.common.learningTopCardColors
import kotlin.math.abs

private const val WRONG_BOOK_SWIPE_THRESHOLD_PX = 80f
private const val NOTICE_AUTO_DISMISS_MS = 3_000L

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WrongBookPage(
    uiState: WrongBookUiState,
    isRefreshing: Boolean,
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
    actionNotice: String?,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onDismissNotice: () -> Unit,
    onTabChange: (WrongBookTab) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSourceFilterChange: (WrongBookSourceFilter) -> Unit,
    onRecordSortChange: (WrongBookRecordSort) -> Unit,
    onToggleKnowledgeTag: (String) -> Unit,
    onGenerateRecommendations: () -> Unit,
    onClearKnowledgeTagSelection: () -> Unit,
    onDeleteSelectedRecords: (Set<Long>) -> Unit,
    onDeleteSelectedRecommendations: (Set<Long>) -> Unit,
    onDeleteRecord: (WrongBookItem) -> Unit,
    onUpdateRecord: (WrongBookItem, Int, String) -> Unit,
    onDeleteRecommendation: (RecommendationItem) -> Unit
) {
    var showSearch by rememberSaveable { mutableStateOf(false) }
    var editingRecord by remember { mutableStateOf<WrongBookItem?>(null) }
    var editingTag by remember { mutableStateOf("") }
    var editingPriority by remember { mutableIntStateOf(3) }
    var expandedRecordId by rememberSaveable(currentTab) { mutableStateOf<Long?>(null) }
    var expandedRecommendationId by rememberSaveable(currentTab) { mutableStateOf<Long?>(null) }
    var selectedRecordIds by rememberSaveable { mutableStateOf<Set<Long>>(emptySet()) }
    var selectedRecommendationIds by rememberSaveable { mutableStateOf<Set<Long>>(emptySet()) }
    val selectedIdsForCurrentTab = if (currentTab == WrongBookTab.Records) selectedRecordIds else selectedRecommendationIds
    val selectionMode = selectedIdsForCurrentTab.isNotEmpty()
    val selectionCount = selectedIdsForCurrentTab.size

    LaunchedEffect(filteredRecords) {
        val visible = filteredRecords.asSequence().map { it.id }.toSet()
        selectedRecordIds = selectedRecordIds.intersect(visible)
    }
    LaunchedEffect(filteredRecommendations) {
        val visible = filteredRecommendations.asSequence().map { it.id }.toSet()
        selectedRecommendationIds = selectedRecommendationIds.intersect(visible)
    }

    val switchTab: (WrongBookTab) -> Unit = { nextTab ->
        if (nextTab != currentTab) {
            expandedRecordId = null
            expandedRecommendationId = null
            selectedRecordIds = emptySet()
            selectedRecommendationIds = emptySet()
            onTabChange(nextTab)
        }
    }
    LaunchedEffect(actionNotice) {
        if (!actionNotice.isNullOrBlank()) {
            delay(NOTICE_AUTO_DISMISS_MS)
            onDismissNotice()
        }
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            HeaderBar(
                showSearch = showSearch,
                onBack = onBack,
                onToggleSearch = { showSearch = !showSearch }
            )
        },
        bottomBar = {
            if (selectionMode) {
                SelectionDeleteBar(
                    selectedCount = selectionCount,
                    onCancel = {
                        if (currentTab == WrongBookTab.Records) {
                            selectedRecordIds = emptySet()
                        } else {
                            selectedRecommendationIds = emptySet()
                        }
                    },
                    onDelete = {
                        if (currentTab == WrongBookTab.Records) {
                            onDeleteSelectedRecords(selectedRecordIds)
                            selectedRecordIds = emptySet()
                        } else {
                            onDeleteSelectedRecommendations(selectedRecommendationIds)
                            selectedRecommendationIds = emptySet()
                        }
                    }
                )
            } else {
                BottomTabBar(
                    currentTab = currentTab,
                    onTabChange = switchTab
                )
            }
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(
                    start = LearningUiStyle.pageHorizontalPadding,
                    end = LearningUiStyle.pageHorizontalPadding,
                    bottom = LearningUiStyle.pageBottomSafePadding
                ),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            if (!actionNotice.isNullOrBlank()) {
                NoticeBar(text = actionNotice)
            }

            when (uiState) {
                WrongBookUiState.Loading -> LoadingPane()
                is WrongBookUiState.Error -> ErrorPane(message = uiState.message, onRetry = onRetry)
                is WrongBookUiState.Success -> {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(currentTab) {
                                var totalDrag = 0f
                                detectHorizontalDragGestures(
                                    onHorizontalDrag = { _, dragAmount ->
                                        totalDrag += dragAmount
                                    },
                                    onDragEnd = {
                                        if (!selectionMode && abs(totalDrag) >= WRONG_BOOK_SWIPE_THRESHOLD_PX) {
                                            when {
                                                totalDrag < 0f && currentTab == WrongBookTab.Records ->
                                                    switchTab(WrongBookTab.Recommendations)

                                                totalDrag > 0f && currentTab == WrongBookTab.Recommendations ->
                                                    switchTab(WrongBookTab.Records)
                                            }
                                        }
                                        totalDrag = 0f
                                    },
                                    onDragCancel = { totalDrag = 0f }
                                )
                            }
                    ) {
                        PullToRefreshBox(
                            isRefreshing = isRefreshing,
                            onRefresh = onRefresh,
                            modifier = Modifier.fillMaxSize()
                        ) {
                            AnimatedContent(
                                targetState = currentTab,
                                transitionSpec = {
                                    wrongBookTabSlideTransition(initialState, targetState)
                                },
                                label = "wrongbook-tab-slide"
                            ) { tab ->
                                WrongBookScrollableContent(
                                    showSearch = showSearch,
                                    currentTab = tab,
                                    searchQuery = searchQuery,
                                    sourceFilter = sourceFilter,
                                    recordSort = recordSort,
                                    filteredRecords = filteredRecords,
                                    filteredRecommendations = filteredRecommendations,
                                    availableKnowledgeTags = availableKnowledgeTags,
                                    selectedKnowledgeTags = selectedKnowledgeTags,
                                    isGeneratingRecommendations = isGeneratingRecommendations,
                                    pendingRecordId = pendingRecordId,
                                    pendingRecommendationId = pendingRecommendationId,
                                    expandedRecordId = expandedRecordId,
                                    expandedRecommendationId = expandedRecommendationId,
                                    selectedRecordIds = selectedRecordIds,
                                    selectedRecommendationIds = selectedRecommendationIds,
                                    selectionMode = selectionMode,
                                    onSearchQueryChange = onSearchQueryChange,
                                    onSourceFilterChange = onSourceFilterChange,
                                    onRecordSortChange = onRecordSortChange,
                                    onToggleKnowledgeTag = onToggleKnowledgeTag,
                                    onGenerateRecommendations = onGenerateRecommendations,
                                    onClearKnowledgeTagSelection = onClearKnowledgeTagSelection,
                                    onLongSelectRecord = { clickedId ->
                                        selectedRecordIds = if (clickedId in selectedRecordIds) {
                                            selectedRecordIds - clickedId
                                        } else {
                                            selectedRecordIds + clickedId
                                        }
                                    },
                                    onLongSelectRecommendation = { clickedId ->
                                        selectedRecommendationIds = if (clickedId in selectedRecommendationIds) {
                                            selectedRecommendationIds - clickedId
                                        } else {
                                            selectedRecommendationIds + clickedId
                                        }
                                    },
                                    onToggleRecordSelected = { clickedId ->
                                        selectedRecordIds = if (clickedId in selectedRecordIds) {
                                            selectedRecordIds - clickedId
                                        } else {
                                            selectedRecordIds + clickedId
                                        }
                                    },
                                    onToggleRecommendationSelected = { clickedId ->
                                        selectedRecommendationIds = if (clickedId in selectedRecommendationIds) {
                                            selectedRecommendationIds - clickedId
                                        } else {
                                            selectedRecommendationIds + clickedId
                                        }
                                    },
                                    onToggleRecordExpand = { clickedId ->
                                        expandedRecordId = if (expandedRecordId == clickedId) null else clickedId
                                    },
                                    onToggleRecommendationExpand = { clickedId ->
                                        expandedRecommendationId =
                                            if (expandedRecommendationId == clickedId) null else clickedId
                                    },
                                    onDeleteRecord = onDeleteRecord,
                                    onDeleteRecommendation = onDeleteRecommendation,
                                    onQuickPriorityChange = { item, priority ->
                                        onUpdateRecord(item, priority.coerceIn(1, 4), item.knowledgeTag)
                                    },
                                    onOpenEditor = { item ->
                                        editingRecord = item
                                        editingTag = item.knowledgeTag
                                        editingPriority = item.priority.coerceIn(1, 4)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    val editTarget = editingRecord
    if (editTarget != null) {
        EditRecordDialog(
            item = editTarget,
            tag = editingTag,
            priority = editingPriority,
            pending = pendingRecordId == editTarget.id,
            onTagChange = { editingTag = it },
            onPriorityChange = { editingPriority = it.coerceIn(1, 4) },
            onDismiss = { editingRecord = null },
            onConfirm = {
                onUpdateRecord(
                    editTarget,
                    editingPriority.coerceIn(1, 4),
                    normalizeKnowledgeTagsForSave(editingTag, editTarget.knowledgeTag)
                )
                editingRecord = null
            }
        )
    }
}

@Composable
private fun HeaderBar(
    showSearch: Boolean,
    onBack: () -> Unit,
    onToggleSearch: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.topCardCorner),
        colors = learningTopCardColors(),
        elevation = CardDefaults.cardElevation(defaultElevation = LearningUiStyle.lowElevation)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(LearningUiStyle.cardInnerPadding),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onBack,
                modifier = Modifier.height(LearningUiStyle.buttonHeight),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) { Text("返回") }
            Text("错题本", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            FilledTonalButton(
                onClick = onToggleSearch,
                shape = RoundedCornerShape(LearningUiStyle.chipCorner),
                modifier = Modifier.height(LearningUiStyle.buttonHeight)
            ) {
                Text(if (showSearch) "收起" else "搜索")
            }
        }
    }
}

@Composable
private fun BottomTabBar(
    currentTab: WrongBookTab,
    onTabChange: (WrongBookTab) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        shape = RoundedCornerShape(LearningUiStyle.topCardCorner),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LearningUiStyle.sectionSpacing, vertical = LearningUiStyle.sectionSpacing),
            horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            BottomTabItem(
                modifier = Modifier.weight(1f),
                title = "错题记录",
                hint = "复盘",
                selected = currentTab == WrongBookTab.Records,
                onClick = { onTabChange(WrongBookTab.Records) }
            )
            BottomTabItem(
                modifier = Modifier.weight(1f),
                title = "AI推荐",
                hint = "推题",
                selected = currentTab == WrongBookTab.Recommendations,
                onClick = { onTabChange(WrongBookTab.Recommendations) }
            )
        }
    }
}

@Composable
private fun BottomTabItem(
    modifier: Modifier,
    title: String,
    hint: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Card(
        modifier = modifier
            .clip(RoundedCornerShape(LearningUiStyle.buttonCorner))
            .clickable(onClick = onClick),
        shape = RoundedCornerShape(LearningUiStyle.buttonCorner),
        colors = CardDefaults.cardColors(
            containerColor =
                if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.56f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = LearningUiStyle.sectionSpacing),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.SemiBold
            )
            Text(
                text = hint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun SelectionDeleteBar(
    selectedCount: Int,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 2.dp),
        shape = RoundedCornerShape(LearningUiStyle.topCardCorner),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.62f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LearningUiStyle.sectionSpacing, vertical = LearningUiStyle.sectionSpacing),
            horizontalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) {
                Text("取消")
            }
            Button(
                onClick = onDelete,
                enabled = selectedCount > 0,
                modifier = Modifier.weight(1.4f),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) {
                Text("删除已选（$selectedCount）")
            }
        }
    }
}

@Composable
private fun NoticeBar(text: String) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.secondaryCardCorner),
        colors = learningNoticeCardColors()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LearningUiStyle.cardInnerPadding, vertical = LearningUiStyle.sectionSpacing),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

@Composable
private fun LoadingPane() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = learningPrimaryCardColors()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 28.dp),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(LearningUiStyle.pageSectionSpacing)
            ) {
                CircularProgressIndicator()
                Text("正在加载错题本数据")
            }
        }
    }
}

@Composable
private fun ErrorPane(message: String, onRetry: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(LearningUiStyle.primaryCardCorner),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = LearningUiStyle.noticeAlpha))
    ) {
        Column(
            modifier = Modifier.padding(LearningUiStyle.cardInnerPaddingLarge),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            Text("错题本加载失败", fontWeight = FontWeight.Bold)
            Text(text = message, color = MaterialTheme.colorScheme.error)
            Button(
                onClick = onRetry,
                modifier = Modifier.widthIn(min = 110.dp),
                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
            ) { Text("重试") }
        }
    }
}

@Composable
private fun WrongBookScrollableContent(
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
    selectedRecordIds: Set<Long>,
    selectedRecommendationIds: Set<Long>,
    selectionMode: Boolean,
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
    onDeleteRecord: (WrongBookItem) -> Unit,
    onDeleteRecommendation: (RecommendationItem) -> Unit,
    onQuickPriorityChange: (WrongBookItem, Int) -> Unit,
    onOpenEditor: (WrongBookItem) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LearningUiStyle.cardInnerPaddingLarge),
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
                        Text(if (currentTab == WrongBookTab.Records) "搜索题目/知识点/答案" else "搜索推荐题")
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
                            pending = pendingRecommendationId == item.id,
                            selectionMode = selectionMode,
                            selected = item.id in selectedRecommendationIds,
                            onToggleSelected = { onToggleRecommendationSelected(item.id) },
                            onLongSelect = { onLongSelectRecommendation(item.id) },
                            onToggleExpand = { onToggleRecommendationExpand(item.id) },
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
        colors = learningPrimaryCardColors()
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
        colors = learningPrimaryCardColors()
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
                val selectedColor = if (value == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.38f))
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

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RecordCard(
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
        colors = learningPrimaryCardColors()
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
                    Text(item.questionText, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (selectionMode) "多选模式：点击勾选" else if (expanded) "点击收起详情" else "点击展开详情",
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
private fun RecommendationCard(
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
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.58f))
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
                    Text(item.questionText, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (selectionMode) "多选模式：点击勾选" else if (expanded) "点击收起详情" else "点击展开详情",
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
                                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = LearningUiStyle.subtleAlpha)
                                ),
                                shape = RoundedCornerShape(LearningUiStyle.buttonCorner)
                            ) {
                                Text(
                                    text = "参考答案：${item.answerText.orEmpty()}",
                                    modifier = Modifier.padding(horizontal = LearningUiStyle.cardInnerPadding, vertical = LearningUiStyle.sectionSpacing),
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
                text = "✓",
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
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = LearningUiStyle.subtleAlpha)
            } else {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)
            }
        )
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
            style = MaterialTheme.typography.labelSmall,
            color = if (highlighted) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun EditRecordDialog(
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
                OutlinedTextField(value = tag, onValueChange = onTagChange, label = { Text("知识点（可多个，逗号分隔）") })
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

private fun compactTime(raw: String): String {
    val normalized = raw.replace('T', ' ')
    return if (normalized.length > 16) normalized.take(16) else normalized
}

private fun parseKnowledgeTags(raw: String): List<String> {
    return raw
        .split(Regex("[、,，;；\\s]+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
}

private fun normalizeKnowledgeTagsForSave(input: String, fallback: String): String {
    val parsed = parseKnowledgeTags(input)
    if (parsed.isNotEmpty()) {
        return parsed.joinToString("、")
    }

    val fallbackParsed = parseKnowledgeTags(fallback)
    if (fallbackParsed.isNotEmpty()) {
        return fallbackParsed.joinToString("、")
    }

    return fallback.trim().ifBlank { "未分类" }
}

private fun wrongBookTabSlideTransition(
    initialTab: WrongBookTab,
    targetTab: WrongBookTab
): ContentTransform {
    val isForward = targetTab.ordinal >= initialTab.ordinal
    return if (isForward) {
        slideInHorizontally(initialOffsetX = { it }) + fadeIn() togetherWith
            slideOutHorizontally(targetOffsetX = { -it / 3 }) + fadeOut()
    } else {
        slideInHorizontally(initialOffsetX = { -it }) + fadeIn() togetherWith
            slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut()
    }
}
