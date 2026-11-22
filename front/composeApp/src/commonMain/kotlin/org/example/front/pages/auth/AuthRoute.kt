package org.example.front.pages.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import org.example.front.core.auth.BackendAuthService
import org.example.front.model.UserProfile
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun AuthRoute(
    authService: BackendAuthService,
    onAuthSuccess: (UserProfile) -> Unit,
    onClose: (() -> Unit)? = null
) {
    // 保留参数以兼容根路由调用；实际实例由 Koin 管理，避免重组时丢失表单状态。
    @Suppress("UNUSED_PARAMETER")
    val injectedAuthService = authService
    val viewModel: AuthViewModel = koinViewModel()
    val uiState by viewModel.state.collectAsState()

    LaunchedEffect(viewModel) {
        viewModel.effects.collect { effect ->
            when (effect) {
                is AuthEffect.Authenticated -> onAuthSuccess(effect.user)
            }
        }
    }

    AuthPage(
        mode = uiState.mode,
        form = uiState.form,
        rememberLogin = uiState.rememberLogin,
        isSubmitting = uiState.isSubmitting,
        errorMessage = uiState.errorMessage,
        onModeChange = { viewModel.dispatch(AuthIntent.ModeChange(it)) },
        onFormChange = { viewModel.dispatch(AuthIntent.FormChange(it)) },
        onRememberLoginChange = { viewModel.dispatch(AuthIntent.RememberLoginChange(it)) },
        onSubmit = { viewModel.dispatch(AuthIntent.Submit) },
        onClose = onClose
    )
}
