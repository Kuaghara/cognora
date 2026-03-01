package org.example.front.pages.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import org.example.front.network.EduApiClient

@Composable
fun AssistantRoute(
    userId: Long,
    apiClient: EduApiClient
) {
    val stateHolder = remember(userId, apiClient) {
        AssistantStateHolder(
            userId = userId,
            apiClient = apiClient
        )
    }
    val scope = rememberCoroutineScope()
    val uiState = stateHolder.uiState

    AssistantPage(
        uiState = uiState,
        quickPrompts = stateHolder.quickPrompts,
        onInputChange = stateHolder::onInputChange,
        onSelectPrompt = stateHolder::onSelectPrompt,
        onClear = stateHolder::clearInput,
        onSend = { scope.launch { stateHolder.send() } }
    )
}
