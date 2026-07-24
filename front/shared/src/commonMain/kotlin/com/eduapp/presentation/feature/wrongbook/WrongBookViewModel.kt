package com.eduapp.presentation.feature.wrongbook

import androidx.lifecycle.viewModelScope
import com.eduapp.presentation.core.BaseMviViewModel
import kotlinx.coroutines.launch

class WrongBookViewModel(private val useCase: WrongBookUseCase) :
    BaseMviViewModel<WrongBookState, WrongBookIntent, WrongBookEffect>(WrongBookState()) {

    override fun onIntent(intent: WrongBookIntent) { when (intent) {
        is WrongBookIntent.Load -> {
            updateState { copy(isLoading = true) }
            viewModelScope.launch {
                useCase.getItems(intent.userId).onSuccess { items -> updateState { copy(items = items, isLoading = false) } }
                    .onFailure { e -> updateState { copy(error = e.message, isLoading = false) } }
            }
        }
        is WrongBookIntent.Delete -> {
            viewModelScope.launch {
                useCase.deleteItem(intent.userId, intent.itemId).onSuccess { load(currentState()) }
                    .onFailure { e -> emitEffect(WrongBookEffect.ShowSnackbar(e.message ?: "删除失败")) }
            }
        }
        WrongBookIntent.DismissError -> updateState { copy(error = null) }
    } }

    private fun load(state: WrongBookState) {
        updateState { copy(isLoading = true) }
        viewModelScope.launch {
            useCase.getItems(0L).onSuccess { items -> updateState { copy(items = items, isLoading = false) } }
        }
    }
}
