package org.example.front.pages.wrongbook

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import front.composeapp.generated.resources.Res
import front.composeapp.generated.resources.ic_feature_photo
import front.composeapp.generated.resources.ic_v10_back
import front.composeapp.generated.resources.ic_v10_spark
import org.example.front.pages.common.V10AppBar
import org.example.front.pages.common.V10Card
import org.example.front.pages.common.V10PrimaryButton
import org.example.front.ui.components.AppButtonVariant
import org.example.front.ui.theme.UiTokens
import kotlin.math.abs

private const val WRONG_BOOK_SWIPE_THRESHOLD_PX = 80f
private val WRONG_BOOK_FLOATING_BAR_RESERVED_PADDING = 88.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WrongBookPage(
    uiState: WrongBookUiState,
    actionNotice: String?,
    onIntent: (WrongBookUiIntent) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(UiTokens.Colors.background)
    ) {
        V10AppBar(
            title = "错题本",
            subtitle = "按知识点和掌握状态复习",
            navigationIcon = Res.drawable.ic_v10_back,
            navigationDescription = "返回",
            onNavigationClick = { onIntent(WrongBookUiIntent.Back) },
            actionIcon = Res.drawable.ic_feature_photo,
            actionDescription = "拍照新增错题",
            onActionClick = { onIntent(WrongBookUiIntent.OpenPhoto) },
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = UiTokens.Spacing.pageHorizontal),
            verticalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space12),
        ) {
            RowTabs(
                currentTab = uiState.currentTab,
                showSearch = uiState.showSearch,
                onSelectTab = { onIntent(WrongBookUiIntent.SelectTab(it)) },
                onToggleSearch = { onIntent(WrongBookUiIntent.ToggleSearch) },
            )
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
                        modifier = Modifier.align(Alignment.BottomCenter)
                    )
                }
            }
        }
    }

    val editor = uiState.editor
    val createForm = uiState.createForm
    if (createForm != null) {
        ManualAddRecordOverlay(
            form = createForm,
            onQuestionChange = {
                onIntent(WrongBookUiIntent.UpdateCreateQuestion(it))
            },
            onWrongAnswerChange = {
                onIntent(WrongBookUiIntent.UpdateCreateWrongAnswer(it))
            },
            onCorrectAnswerChange = {
                onIntent(WrongBookUiIntent.UpdateCreateCorrectAnswer(it))
            },
            onKnowledgeTagChange = {
                onIntent(WrongBookUiIntent.UpdateCreateKnowledgeTag(it))
            },
            onPriorityChange = {
                onIntent(WrongBookUiIntent.UpdateCreatePriority(it))
            },
            onDismiss = { onIntent(WrongBookUiIntent.DismissCreateRecord) },
            onConfirm = { onIntent(WrongBookUiIntent.ConfirmCreateRecord) },
        )
    }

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

@Composable
private fun RowTabs(
    currentTab: WrongBookTab,
    showSearch: Boolean,
    onSelectTab: (WrongBookTab) -> Unit,
    onToggleSearch: () -> Unit,
) {
    androidx.compose.foundation.layout.Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = UiTokens.Spacing.space8),
        horizontalArrangement = Arrangement.spacedBy(UiTokens.Spacing.space8),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(
            WrongBookTab.Records to "全部错题",
            WrongBookTab.Recommendations to "推荐练习",
        ).forEach { (tab, label) ->
            val selected = tab == currentTab
            V10PrimaryButton(
                text = label,
                onClick = { onSelectTab(tab) },
                modifier = Modifier.weight(1f),
                variant = if (selected) {
                    AppButtonVariant.SOFT
                } else {
                    AppButtonVariant.SECONDARY
                },
            )
        }
        Text(
            text = if (showSearch) "收起" else "搜索",
            modifier = Modifier
                .clickable(onClick = onToggleSearch)
                .padding(UiTokens.Spacing.space8),
            style = MaterialTheme.typography.labelMedium,
            color = UiTokens.Colors.primaryStrong,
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
            .swipeTabs(
                currentTab = uiState.currentTab,
                selectionMode = uiState.selectionMode,
                onSelectTab = { onIntent(WrongBookUiIntent.SelectTab(it)) },
            )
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
                                priority = priority.coerceIn(WrongBookPriorityRange),
                                knowledgeTag = item.knowledgeTag
                            )
                        )
                    },
                    onOpenEditor = {
                        onIntent(WrongBookUiIntent.BeginEditRecord(it))
                    },
                    onOpenCreate = {
                        onIntent(WrongBookUiIntent.BeginCreateRecord)
                    },
                )
            }
        }
    }
}

@Composable
private fun Modifier.swipeTabs(
    currentTab: WrongBookTab,
    selectionMode: Boolean,
    onSelectTab: (WrongBookTab) -> Unit,
): Modifier = this.then(
    Modifier.pointerInput(currentTab, selectionMode) {
        var totalDrag = 0f
        detectHorizontalDragGestures(
            onHorizontalDrag = { _, dragAmount ->
                totalDrag += dragAmount
            },
            onDragEnd = {
                if (!selectionMode && abs(totalDrag) >= WRONG_BOOK_SWIPE_THRESHOLD_PX) {
                    when {
                        totalDrag < 0f && currentTab == WrongBookTab.Records ->
                            onSelectTab(WrongBookTab.Recommendations)

                        totalDrag > 0f && currentTab == WrongBookTab.Recommendations ->
                            onSelectTab(WrongBookTab.Records)
                    }
                }
                totalDrag = 0f
            },
            onDragCancel = { totalDrag = 0f },
        )
    }
)
