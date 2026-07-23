package com.eduapp.presentation.core

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

abstract class BaseMviViewModel<State : Any, Intent : Any, Effect : Any>(
    initialState: State,
) : ViewModel() {
    private val _state = MutableStateFlow(initialState)
    val state: StateFlow<State> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<Effect>(extraBufferCapacity = 32)
    val effects: SharedFlow<Effect> = _effects.asSharedFlow()

    protected fun currentState(): State = _state.value

    protected fun updateState(transform: State.() -> State) {
        _state.value = _state.value.transform()
    }

    protected fun emitEffect(effect: Effect) {
        viewModelScope.launch { _effects.emit(effect) }
    }

    abstract fun onIntent(intent: Intent)
}
