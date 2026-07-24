package com.eduapp.presentation.feature.plan

import androidx.lifecycle.viewModelScope
import com.eduapp.presentation.core.BaseMviViewModel
import kotlinx.coroutines.launch

class PlanViewModel(private val planUseCase: PlanUseCase) :
    BaseMviViewModel<PlanState, PlanIntent, PlanEffect>(PlanState()) {

    override fun onIntent(intent: PlanIntent) { when (intent) {
        is PlanIntent.Load -> {
            updateState { copy(isLoading = true, weekStart = intent.weekStart) }
            viewModelScope.launch {
                planUseCase.getWeekPlans(intent.userId, intent.weekStart)
                    .onSuccess { r -> updateState { copy(plans = r.tasks, isLoading = false) } }
                    .onFailure { e -> updateState { copy(error = e.message, isLoading = false) } }
            }
        }
        PlanIntent.DismissError -> updateState { copy(error = null) }
    } }
}
