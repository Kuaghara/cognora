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
    val stateHolder = remember(apiClient, onAuthSuccess) {
        AuthStateHolder(
            apiClient = apiClient,
            onAuthSuccess = onAuthSuccess
        )
    }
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
