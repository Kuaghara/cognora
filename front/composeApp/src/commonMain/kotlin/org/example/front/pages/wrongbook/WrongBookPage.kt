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
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import org.example.front.pages.common.LearningUiStyle
import kotlin.math.abs

private const val WRONG_BOOK_SWIPE_THRESHOLD_PX = 80f
private val WRONG_BOOK_FLOATING_BAR_RESERVED_PADDING = 116.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WrongBookPage(
    uiState: WrongBookUiState,
    actionNotice: String?,
    onIntent: (WrongBookUiIntent) -> Unit
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            HeaderBar(
                showSearch = uiState.showSearch,
                onBack = { onIntent(WrongBookUiIntent.Back) },
                onAddFromPhoto = { onIntent(WrongBookUiIntent.OpenPhoto) },
                onToggleSearch = { onIntent(WrongBookUiIntent.ToggleSearch) }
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
                when (val loadState = uiState.loadState) {
                    WrongBookLoadState.Loading -> LoadingPane()
                    is WrongBookLoadState.Error -> ErrorPane(
                        message = loadState.message,
                        onRetry = { onIntent(WrongBookUiIntent.Retry) }
                    )

                    WrongBookLoadState.Ready -> WrongBookReadyContent(
                        uiState = uiState,
                        onIntent = onIntent
                    )
                }

                if (uiState.selectionMode) {
                    SelectionDeleteBar(
                        selectedCount = uiState.selectedCount,
                        isDeleting = uiState.isBulkDeleting,
                        onCancel = { onIntent(WrongBookUiIntent.CancelSelection) },
                        onDelete = { onIntent(WrongBookUiIntent.DeleteSelected) },
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                    )
                } else {
                    BottomTabBar(
                        currentTab = uiState.currentTab,
                        onTabChange = { onIntent(WrongBookUiIntent.SelectTab(it)) },
                        modifier = Modifier.align(androidx.compose.ui.Alignment.BottomCenter)
                    )
                }
            }
        }
    }

    val editor = uiState.editor
    if (editor != null) {
        EditRecordDialog(
            item = editor.item,
            tag = editor.knowledgeTag,
            priority = editor.priority,
            pending = uiState.pendingRecordId == editor.item.id,
            onTagChange = { onIntent(WrongBookUiIntent.UpdateEditorKnowledgeTag(it)) },
            onPriorityChange = { onIntent(WrongBookUiIntent.UpdateEditorPriority(it)) },
            onDismiss = { onIntent(WrongBookUiIntent.DismissEditor) },
            onConfirm = { onIntent(WrongBookUiIntent.ConfirmEditRecord) }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun WrongBookReadyContent(
    uiState: WrongBookUiState,
    onIntent: (WrongBookUiIntent) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .pointerInput(uiState.currentTab, uiState.selectionMode) {
                var totalDrag = 0f
                detectHorizontalDragGestures(
                    onHorizontalDrag = { _, dragAmount ->
                        totalDrag += dragAmount
                    },
                    onDragEnd = {
                        if (!uiState.selectionMode && abs(totalDrag) >= WRONG_BOOK_SWIPE_THRESHOLD_PX) {
                            when {
                                totalDrag < 0f && uiState.currentTab == WrongBookTab.Records ->
                                    onIntent(
                                        WrongBookUiIntent.SelectTab(WrongBookTab.Recommendations)
                                    )

                                totalDrag > 0f && uiState.currentTab == WrongBookTab.Recommendations ->
                                    onIntent(WrongBookUiIntent.SelectTab(WrongBookTab.Records))
                            }
                        }
                        totalDrag = 0f
                    },
                    onDragCancel = { totalDrag = 0f }
                )
            }
    ) {
        PullToRefreshBox(
            isRefreshing = uiState.isRefreshing,
            onRefresh = { onIntent(WrongBookUiIntent.Refresh) },
            modifier = Modifier.fillMaxSize()
        ) {
            AnimatedContent(
                targetState = uiState.currentTab,
                transitionSpec = {
                    wrongBookTabSlideTransition(initialState, targetState)
                },
                label = "wrongbook-tab-slide"
            ) { tab ->
                WrongBookScrollableContent(
                    showSearch = uiState.showSearch,
                    currentTab = tab,
                    searchQuery = uiState.searchQuery,
                    sourceFilter = uiState.sourceFilter,
                    recordSort = uiState.recordSort,
                    filteredRecords = uiState.filteredRecords,
                    filteredRecommendations = uiState.filteredRecommendations,
                    availableKnowledgeTags = uiState.availableKnowledgeTags,
                    selectedKnowledgeTags = uiState.selectedKnowledgeTags,
                    isGeneratingRecommendations = uiState.isGeneratingRecommendations,
                    pendingRecordId = uiState.pendingRecordId,
                    pendingRecommendationId = uiState.pendingRecommendationId,
                    expandedRecordId = uiState.expandedRecordId,
                    expandedRecommendationId = uiState.expandedRecommendationId,
                    visibleRecommendationAnswerIds = uiState.visibleRecommendationAnswerIds,
                    selectedRecordIds = uiState.selectedRecordIds,
                    selectedRecommendationIds = uiState.selectedRecommendationIds,
                    selectionMode = uiState.selectionMode,
                    bottomContentPadding = WRONG_BOOK_FLOATING_BAR_RESERVED_PADDING,
                    onSearchQueryChange = {
                        onIntent(WrongBookUiIntent.UpdateSearchQuery(it))
                    },
                    onSourceFilterChange = {
                        onIntent(WrongBookUiIntent.SelectSourceFilter(it))
                    },
                    onRecordSortChange = {
                        onIntent(WrongBookUiIntent.SelectRecordSort(it))
                    },
                    onToggleKnowledgeTag = {
                        onIntent(WrongBookUiIntent.ToggleKnowledgeTag(it))
                    },
                    onGenerateRecommendations = {
                        onIntent(WrongBookUiIntent.GenerateRecommendations)
                    },
                    onClearKnowledgeTagSelection = {
                        onIntent(WrongBookUiIntent.ClearKnowledgeTags)
                    },
                    onLongSelectRecord = {
                        onIntent(WrongBookUiIntent.ToggleRecordSelected(it))
                    },
                    onLongSelectRecommendation = {
                        onIntent(WrongBookUiIntent.ToggleRecommendationSelected(it))
                    },
                    onToggleRecordSelected = {
                        onIntent(WrongBookUiIntent.ToggleRecordSelected(it))
                    },
                    onToggleRecommendationSelected = {
                        onIntent(WrongBookUiIntent.ToggleRecommendationSelected(it))
                    },
                    onToggleRecordExpand = {
                        onIntent(WrongBookUiIntent.ToggleRecordExpanded(it))
                    },
                    onToggleRecommendationExpand = {
                        onIntent(WrongBookUiIntent.ToggleRecommendationExpanded(it))
                    },
                    onToggleRecommendationAnswer = {
                        onIntent(WrongBookUiIntent.ToggleRecommendationAnswer(it))
                    },
                    onDeleteRecord = {
                        onIntent(WrongBookUiIntent.DeleteRecord(it))
                    },
                    onDeleteRecommendation = {
                        onIntent(WrongBookUiIntent.DeleteRecommendation(it))
                    },
                    onQuickPriorityChange = { item, priority ->
                        onIntent(
                            WrongBookUiIntent.UpdateRecord(
                                item = item,
                                priority = priority.coerceIn(1, 4),
                                knowledgeTag = item.knowledgeTag
                            )
                        )
                    },
                    onOpenEditor = {
                        onIntent(WrongBookUiIntent.BeginEditRecord(it))
                    }
                )
            }
        }
    }
}
