package com.eduapp.presentation.feature.wrongbook

import com.eduapp.data.model.WrongBookItem

data class WrongBookState(
    val items: List<WrongBookItem> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
)

sealed interface WrongBookIntent {
    data class Load(val userId: Long) : WrongBookIntent
    data class Delete(val itemId: Long, val userId: Long) : WrongBookIntent
    data object DismissError : WrongBookIntent
}

sealed interface WrongBookEffect {
    data class ShowSnackbar(val message: String) : WrongBookEffect
}
