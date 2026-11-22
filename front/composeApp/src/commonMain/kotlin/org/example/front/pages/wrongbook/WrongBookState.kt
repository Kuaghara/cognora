package org.example.front.pages.wrongbook

import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem

sealed interface WrongBookLoadState {
    data object Loading : WrongBookLoadState
    data object Ready : WrongBookLoadState
    data class Error(val message: String) : WrongBookLoadState
}

data class WrongBookEditorState(
    val item: WrongBookItem,
    val knowledgeTag: String,
    val priority: Int
)

data class WrongBookUiState(
    val userId: Long = 0L,
    val loadState: WrongBookLoadState = WrongBookLoadState.Loading,
    val isRefreshing: Boolean = false,
    val currentTab: WrongBookTab = WrongBookTab.Records,
    val searchQuery: String = "",
    val sourceFilter: WrongBookSourceFilter = WrongBookSourceFilter.All,
    val recordSort: WrongBookRecordSort = WrongBookRecordSort.UpdatedAtDesc,
    val showSearch: Boolean = false,
    val records: List<WrongBookItem> = emptyList(),
    val recommendations: List<RecommendationItem> = emptyList(),
    val availableKnowledgeTags: List<String> = emptyList(),
    val selectedKnowledgeTags: Set<String> = emptySet(),
    val expandedRecordId: Long? = null,
    val expandedRecommendationId: Long? = null,
    val visibleRecommendationAnswerIds: Set<Long> = emptySet(),
    val selectedRecordIds: Set<Long> = emptySet(),
    val selectedRecommendationIds: Set<Long> = emptySet(),
    val editor: WrongBookEditorState? = null,
    val pendingRecordId: Long? = null,
    val pendingRecommendationId: Long? = null,
    val isGeneratingRecommendations: Boolean = false,
    val isBulkDeleting: Boolean = false
) {
    val filteredRecords: List<WrongBookItem>
        get() = filterAndSortWrongBookRecords(
            input = records,
            searchQuery = searchQuery,
            sourceFilter = sourceFilter,
            sort = recordSort
        )

    val filteredRecommendations: List<RecommendationItem>
        get() = filterAndSortWrongBookRecommendations(
            input = recommendations,
            searchQuery = searchQuery
        )

    val selectionMode: Boolean
        get() = when (currentTab) {
            WrongBookTab.Records -> selectedRecordIds.isNotEmpty()
            WrongBookTab.Recommendations -> selectedRecommendationIds.isNotEmpty()
        }

    val selectedCount: Int
        get() = when (currentTab) {
            WrongBookTab.Records -> selectedRecordIds.size
            WrongBookTab.Recommendations -> selectedRecommendationIds.size
        }
}

enum class WrongBookTab {
    Records,
    Recommendations
}

enum class WrongBookSourceFilter {
    All,
    Photo,
    Recite
}

enum class WrongBookRecordSort {
    UpdatedAtDesc,
    ErrorCountDesc,
    PriorityDesc
}

internal fun filterAndSortWrongBookRecords(
    input: List<WrongBookItem>,
    searchQuery: String,
    sourceFilter: WrongBookSourceFilter,
    sort: WrongBookRecordSort
): List<WrongBookItem> {
    val normalizedQuery = searchQuery.trim().lowercase()
    val filtered = input
        .asSequence()
        .filter { sourceFilter.matches(it.sourceType) }
        .filter { item ->
            if (normalizedQuery.isBlank()) {
                true
            } else {
                item.questionText.contains(normalizedQuery, ignoreCase = true) ||
                    item.knowledgeTag.contains(normalizedQuery, ignoreCase = true) ||
                    item.wrongAnswer.contains(normalizedQuery, ignoreCase = true) ||
                    item.correctAnswer.contains(normalizedQuery, ignoreCase = true) ||
                    item.note.orEmpty().contains(normalizedQuery, ignoreCase = true)
            }
        }
        .toList()

    return when (sort) {
        WrongBookRecordSort.UpdatedAtDesc -> filtered.sortedWith(
            compareByDescending<WrongBookItem> { it.updatedAt }.thenByDescending { it.errorCount }
        )

        WrongBookRecordSort.ErrorCountDesc -> filtered.sortedWith(
            compareByDescending<WrongBookItem> { it.errorCount }.thenByDescending { it.updatedAt }
        )

        WrongBookRecordSort.PriorityDesc -> filtered.sortedWith(
            compareByDescending<WrongBookItem> { it.priority }.thenByDescending { it.updatedAt }
        )
    }
}

internal fun filterAndSortWrongBookRecommendations(
    input: List<RecommendationItem>,
    searchQuery: String
): List<RecommendationItem> {
    val normalizedQuery = searchQuery.trim().lowercase()
    return input
        .filter { item ->
            if (normalizedQuery.isBlank()) {
                true
            } else {
                item.questionText.contains(normalizedQuery, ignoreCase = true) ||
                    item.knowledgeTag.contains(normalizedQuery, ignoreCase = true) ||
                    item.reason.contains(normalizedQuery, ignoreCase = true) ||
                    item.answerText.orEmpty().contains(normalizedQuery, ignoreCase = true)
            }
        }
        .sortedWith(
            compareByDescending<RecommendationItem> { it.createdAt }.thenByDescending { it.priority }
        )
}

private fun WrongBookSourceFilter.matches(sourceType: String): Boolean {
    return when (this) {
        WrongBookSourceFilter.All -> true
        WrongBookSourceFilter.Photo ->
            sourceType.contains("photo", ignoreCase = true) ||
                sourceType.contains("problem", ignoreCase = true) ||
                sourceType.contains("拍题", ignoreCase = true)

        WrongBookSourceFilter.Recite ->
            sourceType.contains("recite", ignoreCase = true) ||
                sourceType.contains("speech", ignoreCase = true) ||
                sourceType.contains("背诵", ignoreCase = true)
    }
}
