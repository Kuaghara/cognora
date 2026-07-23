package com.eduapp.presentation.feature.auth

import androidx.lifecycle.viewModelScope
import com.eduapp.presentation.core.BaseMviViewModel
import kotlinx.coroutines.launch

class AuthViewModel(private val authUseCase: AuthUseCase) : BaseMviViewModel<AuthState, AuthIntent, AuthEffect>(AuthState()) {
    override fun onIntent(intent: AuthIntent) = when (intent) {
        is AuthIntent.InputChanged -> updateState { when (intent.field) { AuthField.Username -> copy(username = intent.value, errorMessage = null); AuthField.Password -> copy(password = intent.value, errorMessage = null); AuthField.ConfirmPassword -> copy(confirmPassword = intent.value, errorMessage = null); AuthField.DisplayName -> copy(displayName = intent.value); AuthField.Grade -> copy(grade = intent.value) } }
        AuthIntent.ToggleMode -> updateState { copy(mode = if (mode == AuthMode.Login) AuthMode.Register else AuthMode.Login, errorMessage = null) }
        AuthIntent.DismissError -> updateState { copy(errorMessage = null) }
        AuthIntent.Submit -> submit()
    }

    private fun submit() {
        val state = currentState()
        val error = when { state.username.isBlank() || state.password.isBlank() -> "用户名和密码不能为空"; state.mode == AuthMode.Register && state.password != state.confirmPassword -> "两次输入的密码不一致"; else -> null }
        if (error != null) { updateState { copy(errorMessage = error) }; emitEffect(AuthEffect.ShowSnackbar(error)); return }
        updateState { copy(isSubmitting = true, errorMessage = null) }
        viewModelScope.launch {
            val result = if (state.mode == AuthMode.Login) authUseCase.login(state.username.trim(), state.password) else authUseCase.register(state.username.trim(), state.password, state.displayName.trim().ifBlank { null }, state.grade.trim().ifBlank { null })
            result.fold(onSuccess = { updateState { copy(isSubmitting = false) }; emitEffect(AuthEffect.NavigateToHome) }, onFailure = { error -> val message = error.message ?: "请求失败，请稍后重试"; updateState { copy(isSubmitting = false, errorMessage = message) }; emitEffect(AuthEffect.ShowSnackbar(message)) })
        }
    }
}
