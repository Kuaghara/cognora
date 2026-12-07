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

data class WrongBookCreateFormState(
    val questionText: String = "",
    val wrongAnswer: String = "",
    val correctAnswer: String = "",
    val knowledgeTag: String = "",
    val priority: Int = 3,
    val idempotencyKey: String,
    val isSubmitting: Boolean = false,
    val errors: WrongBookCreateFormErrors = WrongBookCreateFormErrors(),
    val submitError: String? = null
)

data class WrongBookCreateFormErrors(
    val questionText: String? = null,
    val wrongAnswer: String? = null,
    val correctAnswer: String? = null,
    val knowledgeTag: String? = null,
    val priority: String? = null
) {
    val hasErrors: Boolean
        get() = listOf(
            questionText,
            wrongAnswer,
            correctAnswer,
            knowledgeTag,
            priority,
        ).any { it != null }
}

internal const val WRONG_BOOK_TEXT_MAX_LENGTH = 100_000
internal const val WRONG_BOOK_KNOWLEDGE_TAG_MAX_LENGTH = 128
internal val WrongBookPriorityRange = 1..5

internal fun WrongBookCreateFormState.validate(): WrongBookCreateFormErrors {
    val question = questionText.trim()
    return WrongBookCreateFormErrors(
        questionText = when {
            question.isEmpty() -> "请输入题目内容"
            questionText.length > WRONG_BOOK_TEXT_MAX_LENGTH ->
                "题目不能超过 $WRONG_BOOK_TEXT_MAX_LENGTH 个字符"

            else -> null
        },
        wrongAnswer = if (wrongAnswer.length > WRONG_BOOK_TEXT_MAX_LENGTH) {
            "错误答案不能超过 $WRONG_BOOK_TEXT_MAX_LENGTH 个字符"
        } else {
            null
        },
        correctAnswer = if (correctAnswer.length > WRONG_BOOK_TEXT_MAX_LENGTH) {
            "正确答案不能超过 $WRONG_BOOK_TEXT_MAX_LENGTH 个字符"
        } else {
            null
        },
        knowledgeTag = if (knowledgeTag.trim().length > WRONG_BOOK_KNOWLEDGE_TAG_MAX_LENGTH) {
            "知识点不能超过 $WRONG_BOOK_KNOWLEDGE_TAG_MAX_LENGTH 个字符"
        } else {
            null
        },
        priority = if (priority !in WrongBookPriorityRange) {
            "优先级需要在 1–5 之间"
        } else {
            null
        },
    )
}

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
    val createForm: WrongBookCreateFormState? = null,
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
    Recite,
    Manual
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

        WrongBookSourceFilter.Manual ->
            sourceType.contains("manual", ignoreCase = true) ||
                sourceType.contains("手工", ignoreCase = true)
    }
}
