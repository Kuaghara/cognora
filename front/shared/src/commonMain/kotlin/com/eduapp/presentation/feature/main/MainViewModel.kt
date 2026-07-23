package com.eduapp.presentation.feature.main

import androidx.lifecycle.viewModelScope
import com.eduapp.presentation.core.BaseMviViewModel
import kotlinx.coroutines.launch

class MainViewModel(
    private val mainUseCase: MainUseCase,
) : BaseMviViewModel<MainState, MainIntent, MainEffect>(MainState()) {

    override fun onIntent(intent: MainIntent) {
        when (intent) {
            is MainIntent.Load -> load(intent.userId, intent.displayName)
            MainIntent.Retry -> { /* reload with last params */ }
        }
    }

    private fun load(userId: Long, displayName: String) {
        updateState { copy(isLoading = true, error = null, greeting = "你好，${displayName.ifBlank { "${userId}号同学" }}") }
        viewModelScope.launch {
            try {
                val data = mainUseCase.loadDashboard(userId, weekStart = "2026-01-01")
                updateState {
                    copy(
                        greeting = "你好，${displayName.ifBlank { "${userId}号同学" }}",
                        weekRange = data.weekRange,
                        totalProblems = data.totalProblems,
                        correctProblems = data.correctProblems,
                        totalRecites = data.totalRecites,
                        summaryAccuracy = data.accuracy,
                        photoProgress = data.photoProgress,
                        reciteProgress = data.reciteProgress,
                        pendingWrongCount = data.pendingWrongCount,
                        weakPoints = data.weakPoints,
                        recommendations = data.recommendations,
                        todayTasks = data.todayTasks,
                        isLoading = false,
                    )
                }
            } catch (e: Exception) {
                updateState { copy(error = e.message, isLoading = false) }
                emitEffect(MainEffect.ShowSnackbar(e.message ?: "加载失败"))
            }
        }
    }
}
