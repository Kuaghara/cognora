package com.eduapp.presentation.feature.main

import com.eduapp.data.model.RecommendationItem
import com.eduapp.data.model.StudyPlanItem
import com.eduapp.data.model.WeeklyReport
import com.eduapp.data.model.WrongBookItem

data class MainState(
    val greeting: String = "你好",
    val weekRange: String = "",
    val totalProblems: Int = 0,
    val correctProblems: Int = 0,
    val totalRecites: Int = 0,
    val summaryAccuracy: Double = 0.0,
    val photoProgress: Float = 0f,
    val reciteProgress: Float = 0f,
    val pendingWrongCount: Int = 0,
    val weakPoints: List<WeakPointUi> = emptyList(),
    val recommendations: List<RecUi> = emptyList(),
    val todayTasks: List<TaskUi> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

data class WeakPointUi(val tag: String, val count: Int)
data class RecUi(val id: Long, val question: String, val tag: String, val reason: String, val priority: Int)
data class TaskUi(val id: Long, val type: String, val title: String, val isLongTerm: Boolean)

sealed interface MainIntent {
    data class Load(val userId: Long, val displayName: String) : MainIntent
    data object Retry : MainIntent
}

sealed interface MainEffect {
    data class ShowSnackbar(val message: String) : MainEffect
    data class NavigateTo(val destination: String) : MainEffect
}
