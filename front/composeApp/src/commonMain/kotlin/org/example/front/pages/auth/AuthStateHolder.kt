package org.example.front.pages.auth

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.example.front.model.LoginRequest
import org.example.front.model.RegisterRequest
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient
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

class AuthStateHolder(
    private val apiClient: EduApiClient,
    initialOnAuthSuccess: (UserProfile) -> Unit
) {
    var onAuthSuccess: (UserProfile) -> Unit = initialOnAuthSuccess
    var uiState by mutableStateOf(
        LoginSessionStore.load()?.let { saved ->
            AuthUiState(
                form = AuthFormState(
                    username = saved.username,
                    password = saved.password
                ),
                rememberLogin = true
            )
        } ?: AuthUiState()
    )
        private set

    fun onModeChange(mode: AuthMode) {
        if (uiState.isSubmitting || uiState.mode == mode) return
        uiState = uiState.copy(mode = mode, errorMessage = null)
    }

    fun onFormChange(form: AuthFormState) {
        if (uiState.isSubmitting) return
        uiState = uiState.copy(form = form, errorMessage = null)
    }

    fun onRememberLoginChange(remember: Boolean) {
        if (uiState.isSubmitting) return
        uiState = uiState.copy(rememberLogin = remember)
    }

    suspend fun submit() {
        if (uiState.isSubmitting) return

        val form = uiState.form
        val username = form.username.trim()
        val password = form.password

        if (username.isBlank() || password.isBlank()) {
            uiState = uiState.copy(errorMessage = "用户名和密码不能为空")
            return
        }
        if (uiState.mode == AuthMode.Register && form.password != form.confirmPassword) {
            uiState = uiState.copy(errorMessage = "两次输入的密码不一致")
            return
        }

        uiState = uiState.copy(isSubmitting = true, errorMessage = null)

        val result = when (uiState.mode) {
            AuthMode.Login -> apiClient.login(
                LoginRequest(
                    username = username,
                    password = password
                )
            )

            AuthMode.Register -> apiClient.register(
                RegisterRequest(
                    username = username,
                    password = password,
                    displayName = form.displayName.trim().ifBlank { null },
                    grade = form.grade.trim().ifBlank { null }
                )
            )
        }

        result.fold(
            onSuccess = { user ->
                if (uiState.rememberLogin) {
                    LoginSessionStore.save(LoginSessionData(username = username, password = password))
                } else {
                    LoginSessionStore.clear()
                }
                uiState = uiState.copy(isSubmitting = false)
                onAuthSuccess(user)
            },
            onFailure = { error ->
                uiState = uiState.copy(
                    isSubmitting = false,
                    errorMessage = error.message ?: "请求失败，请稍后重试"
                )
            }
        )
    }
}
