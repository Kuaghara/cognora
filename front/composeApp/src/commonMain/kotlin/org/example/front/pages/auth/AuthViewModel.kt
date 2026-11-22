package org.example.front.pages.auth

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.example.front.core.auth.AuthSession
import org.example.front.core.auth.BackendAuthService
import org.example.front.model.UserProfile
import org.example.front.platform.LoginSessionData
import org.example.front.platform.LoginSessionStore

enum class AuthMode {
    Login,
    Register
}

data class AuthFormState(
    val username: String = "",
    val password: String = "",
    val confirmPassword: String = "",
    val displayName: String = "",
    val grade: String = ""
)

data class AuthUiState(
    val mode: AuthMode = AuthMode.Login,
    val form: AuthFormState = AuthFormState(),
    val rememberLogin: Boolean = false,
    val isSubmitting: Boolean = false,
    val errorMessage: String? = null
)

sealed interface AuthIntent {
    data class ModeChange(val mode: AuthMode) : AuthIntent
    data class FormChange(val form: AuthFormState) : AuthIntent
    data class RememberLoginChange(val remember: Boolean) : AuthIntent
    data object Submit : AuthIntent
}

sealed interface AuthEffect {
    data class Authenticated(val user: UserProfile) : AuthEffect
}

class AuthViewModel(
    private val authService: BackendAuthService
) : ViewModel() {
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<AuthUiState> = _state.asStateFlow()

    private val _effects = MutableSharedFlow<AuthEffect>(extraBufferCapacity = 1)
    val effects: SharedFlow<AuthEffect> = _effects.asSharedFlow()

    fun dispatch(intent: AuthIntent) {
        when (intent) {
            is AuthIntent.ModeChange -> {
                if (_state.value.isSubmitting || _state.value.mode == intent.mode) return
                _state.value = _state.value.copy(mode = intent.mode, errorMessage = null)
            }

            is AuthIntent.FormChange -> {
                if (_state.value.isSubmitting) return
                _state.value = _state.value.copy(form = intent.form, errorMessage = null)
            }

            is AuthIntent.RememberLoginChange -> {
                if (_state.value.isSubmitting) return
                _state.value = _state.value.copy(rememberLogin = intent.remember)
            }

            AuthIntent.Submit -> submit()
        }
    }

    private fun submit() {
        val snapshot = _state.value
        if (snapshot.isSubmitting) return
        val validationError = validateAuthForm(snapshot)
        if (validationError != null) {
            _state.value = snapshot.copy(errorMessage = validationError)
            return
        }

        val username = snapshot.form.username.trim()
        val password = snapshot.form.password
        _state.value = snapshot.copy(isSubmitting = true, errorMessage = null)

        viewModelScope.launch {
            runCatching {
                when (snapshot.mode) {
                    AuthMode.Login -> authService.login(username, password)
                    AuthMode.Register -> authService.register(
                        username = username,
                        password = password,
                        displayName = snapshot.form.displayName.trim().ifBlank { null },
                        grade = snapshot.form.grade.trim().ifBlank { null }
                    )
                }
            }.fold(
                onSuccess = { session ->
                    persistRememberedUsername(username, snapshot.rememberLogin)
                    _state.value = _state.value.copy(isSubmitting = false)
                    _effects.emit(AuthEffect.Authenticated(session.toUserProfile()))
                },
                onFailure = { error ->
                    _state.value = _state.value.copy(
                        isSubmitting = false,
                        errorMessage = error.message ?: "请求失败，请稍后重试"
                    )
                }
            )
        }
    }

    private fun persistRememberedUsername(username: String, remember: Boolean) {
        if (remember) {
            LoginSessionStore.save(LoginSessionData(username = username))
        } else {
            LoginSessionStore.clear()
        }
    }
}

internal fun initialState(): AuthUiState {
    return LoginSessionStore.load()?.let { saved ->
        AuthUiState(
            form = AuthFormState(username = saved.username),
            rememberLogin = true
        )
    } ?: AuthUiState()
}

internal fun validateAuthForm(state: AuthUiState): String? {
    val username = state.form.username.trim()
    val password = state.form.password
    return when {
        username.isBlank() || password.isBlank() -> "用户名和密码不能为空"
        state.mode == AuthMode.Register && password != state.form.confirmPassword ->
            "两次输入的密码不一致"

        else -> null
    }
}

fun AuthSession.toUserProfile(): UserProfile = UserProfile(
    userId = stableLegacyUserId(user.publicId),
    publicId = user.publicId,
    username = user.username,
    displayName = user.displayName,
    avatarKey = user.avatarKey,
    grade = user.grade
)

private fun stableLegacyUserId(publicId: String): Long {
    var hash = 1125899906842597L
    publicId.forEach { character ->
        hash = 31L * hash + character.code
    }
    return hash and Long.MAX_VALUE
}
