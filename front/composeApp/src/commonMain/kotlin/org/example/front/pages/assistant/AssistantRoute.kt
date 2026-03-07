package org.example.front.pages.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch

@Composable
fun AssistantRoute(stateHolder: AssistantStateHolder) {
    LaunchedEffect(stateHolder) {
        stateHolder.loadHistoryIfNeeded()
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
