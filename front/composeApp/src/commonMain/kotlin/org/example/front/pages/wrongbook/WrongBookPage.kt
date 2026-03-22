package org.example.front.pages.wrongbook

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.pages.common.LearningUiStyle
import kotlin.math.abs

private const val WRONG_BOOK_SWIPE_THRESHOLD_PX = 80f
private const val NOTICE_AUTO_DISMISS_MS = 3_000L
private val WRONG_BOOK_FLOATING_BAR_RESERVED_PADDING = 116.dp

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
    val selectedIdsForCurrentTab =
        if (currentTab == WrongBookTab.Records) selectedRecordIds else selectedRecommendationIds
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
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(
                    start = LearningUiStyle.pageHorizontalPadding,
                    end = LearningUiStyle.pageHorizontalPadding,
                    bottom = LearningUiStyle.sectionSpacing
                ),
            verticalArrangement = Arrangement.spacedBy(LearningUiStyle.sectionSpacing)
        ) {
            if (!actionNotice.isNullOrBlank()) {
                NoticeBar(text = actionNotice)
            }

            Box(modifier = Modifier.fillMaxSize()) {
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
                                        bottomContentPadding = WRONG_BOOK_FLOATING_BAR_RESERVED_PADDING,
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
                                            selectedRecommendationIds =
                                                if (clickedId in selectedRecommendationIds) {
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
                                            selectedRecommendationIds =
                                                if (clickedId in selectedRecommendationIds) {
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
                        },
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                    )
                } else {
                    BottomTabBar(
                        currentTab = currentTab,
                        onTabChange = switchTab,
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                    )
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
