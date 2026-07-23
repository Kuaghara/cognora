package com.eduapp.presentation.feature.plan

import com.eduapp.data.model.StudyPlanItem

data class PlanState(
    val plans: List<StudyPlanItem> = emptyList(),
    val weekStart: String = "",
    val isLoading: Boolean = true,
    val error: String? = null,
)

sealed interface PlanIntent {
    data class Load(val userId: Long, val weekStart: String) : PlanIntent
    data object DismissError : PlanIntent
}

sealed interface PlanEffect {
    data class ShowSnackbar(val message: String) : PlanEffect
}
