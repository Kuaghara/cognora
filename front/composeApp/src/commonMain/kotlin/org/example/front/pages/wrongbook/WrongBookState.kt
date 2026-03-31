package org.example.front.pages.wrongbook

import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem

sealed interface WrongBookUiState {
    data object Loading : WrongBookUiState
    data class Error(val message: String) : WrongBookUiState
    data class Success(val snapshot: WrongBookSnapshot) : WrongBookUiState
}

data class WrongBookSnapshot(
    val records: List<WrongBookItem>,
    val recommendations: List<RecommendationItem>,
    val availableKnowledgeTags: List<String>,
    val syncNotice: String? = null
)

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
