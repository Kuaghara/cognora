package org.example.front.pages.main

sealed interface MainPageUiState {
    data object Loading : MainPageUiState
    data class Error(val message: String) : MainPageUiState
    data object Empty : MainPageUiState
    data class Success(val dashboard: MainPageDashboard) : MainPageUiState
}

data class MainPageDashboard(
    val greeting: String,
    val weekRange: String,
    val summaryAccuracy: Double,
    val totalProblems: Int,
    val correctProblems: Int,
    val totalRecites: Int,
    val totalLearningLoad: Int,
    val photoProgress: Float,
    val reciteProgress: Float,
    val pendingWrongCount: Int,
    val aiRecommendationCount: Int,
    val weakPoints: List<WeakPoint>,
    val recommendationFeed: List<MainRecommendation>
)

data class WeakPoint(
    val knowledgeTag: String,
    val count: Int
)

data class MainRecommendation(
    val id: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val priority: Int
)
