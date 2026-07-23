package com.eduapp.presentation.feature.space

import androidx.lifecycle.viewModelScope
import com.eduapp.presentation.core.BaseMviViewModel
import kotlinx.coroutines.launch

class SpaceViewModel(private val spaceUseCase: SpaceUseCase) :
    BaseMviViewModel<SpaceState, SpaceIntent, SpaceEffect>(SpaceState()) {

    override fun onIntent(intent: SpaceIntent) = when (intent) {
        is SpaceIntent.Load -> load(intent.userId)
        is SpaceIntent.SelectSpace -> activate(intent.spaceId, currentState().userId)
        SpaceIntent.ShowCreateDialog -> updateState { copy(showCreateDialog = true, error = null) }
        SpaceIntent.DismissCreateDialog -> updateState { copy(showCreateDialog = false) }
        is SpaceIntent.SetNewName -> updateState { copy(newSpaceName = intent.name) }
        is SpaceIntent.SetNewTemplate -> updateState { copy(newSpaceTemplate = intent.template) }
        is SpaceIntent.SetNewGoal -> updateState { copy(newSpaceGoal = intent.goal) }
        is SpaceIntent.SetNewExamDate -> updateState { copy(newSpaceExamDate = intent.date) }
        SpaceIntent.CreateSpace -> create()
        is SpaceIntent.DeleteSpace -> delete(intent.spaceId)
        SpaceIntent.DismissError -> updateState { copy(error = null) }
    }

    private fun load(userId: Long) {
        updateState { copy(isLoading = true, userId = userId) }
        viewModelScope.launch {
            val spaces = spaceUseCase.getSpaces(userId).getOrElse { emptyList() }
            val current = spaceUseCase.getCurrentSpace(userId).getOrNull()
            val templates = spaceUseCase.getTemplates(userId).getOrElse { emptyList() }
            updateState { copy(spaces = spaces, currentSpace = current, templates = templates, isLoading = false) }
        }
    }

    private fun activate(spaceId: Long, userId: Long) {
        updateState { copy(isMutating = true) }
        viewModelScope.launch {
            spaceUseCase.activateSpace(spaceId, userId).onSuccess {
                load(userId)
                emitEffect(SpaceEffect.SpaceChanged(spaceId))
            }.onFailure { e ->
                updateState { copy(error = e.message, isMutating = false) }
                emitEffect(SpaceEffect.ShowSnackbar(e.message ?: "激活失败"))
            }
        }
    }

    private fun create() {
        val s = currentState()
        updateState { copy(isCreating = true) }
        viewModelScope.launch {
            spaceUseCase.createSpace(s.userId, s.newSpaceName, s.newSpaceTemplate, s.newSpaceGoal.ifBlank { null }, s.newSpaceExamDate.ifBlank { null })
                .onSuccess {
                    updateState { copy(showCreateDialog = false, isCreating = false, newSpaceName = "", newSpaceGoal = "", newSpaceExamDate = "") }
                    load(s.userId)
                    emitEffect(SpaceEffect.ShowSnackbar("学习空间已创建"))
                }.onFailure { e ->
                    updateState { copy(error = e.message, isCreating = false) }
                    emitEffect(SpaceEffect.ShowSnackbar(e.message ?: "创建失败"))
                }
        }
    }

    private fun delete(spaceId: Long) {
        val userId = currentState().userId
        viewModelScope.launch {
            spaceUseCase.deleteSpace(spaceId, userId).onSuccess {
                load(userId)
            }.onFailure { e ->
                emitEffect(SpaceEffect.ShowSnackbar(e.message ?: "删除失败"))
            }
        }
    }
}
