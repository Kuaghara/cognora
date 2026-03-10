package org.example.front.pages.assistant

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable
fun AssistantRoute(stateHolder: AssistantStateHolder) {
    LaunchedEffect(stateHolder) {
        stateHolder.loadHistoryIfNeeded()
    }

    val scope = rememberCoroutineScope()
    var sendJob by remember(stateHolder) { mutableStateOf<Job?>(null) }
    val uiState = stateHolder.uiState

    DisposableEffect(stateHolder) {
        onDispose {
            sendJob?.cancel()
            stateHolder.cancelStreaming()
        }
    }

    AssistantPage(
        uiState = uiState,
        quickPrompts = stateHolder.quickPrompts,
        onInputChange = stateHolder::onInputChange,
        onSelectPrompt = stateHolder::onSelectPrompt,
        onSend = {
            sendJob?.cancel()
            sendJob = scope.launch { stateHolder.send() }
        }
    )
}
