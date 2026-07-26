package org.example.front.pages.auth

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.example.front.model.UserProfile
import org.example.front.network.EduApiClient

@Composable
fun AuthRoute(
    apiClient: EduApiClient,
    onAuthSuccess: (UserProfile) -> Unit,
    onClose: (() -> Unit)? = null
) {
    val stateHolder = remember(apiClient) {
        AuthStateHolder(
            apiClient = apiClient,
            initialOnAuthSuccess = onAuthSuccess
        )
    }
    // 保持 onAuthSuccess 引用最新，避免 onAuthSuccess lambda 变化（父级重组）
    // 时 remember 重建 StateHolder 导致用户已输入的表单内容丢失。
    stateHolder.onAuthSuccess = onAuthSuccess
    val scope = rememberCoroutineScope()
    val uiState = stateHolder.uiState

    AuthPage(
        mode = uiState.mode,
        form = uiState.form,
        rememberLogin = uiState.rememberLogin,
        isSubmitting = uiState.isSubmitting,
        errorMessage = uiState.errorMessage,
        onModeChange = stateHolder::onModeChange,
        onFormChange = stateHolder::onFormChange,
        onRememberLoginChange = stateHolder::onRememberLoginChange,
        onSubmit = { scope.launch { stateHolder.submit() } },
        onClose = onClose
    )
}
