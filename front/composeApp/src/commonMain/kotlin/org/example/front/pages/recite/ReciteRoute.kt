package org.example.front.pages.recite

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import org.example.front.network.EduApiClient
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ReciteRoute(
    userId: Long,
    apiClient: EduApiClient,
    onBack: () -> Unit
) {
    val stateHolder = remember(userId, apiClient) {
        ReciteStateHolder(
            userId = userId,
            apiClient = apiClient
        )
    }
    val scope = rememberCoroutineScope()
    val uiState = stateHolder.uiState

    DisposableEffect(stateHolder) {
        onDispose {
            stateHolder.cancelStreaming()
            stateHolder.release()
        }
    }

    LaunchedEffect(stateHolder) {
        stateHolder.loadArticles()
    }

    LaunchedEffect(uiState.isRecording, uiState.isPaused) {
        while (stateHolder.uiState.isRecording && !stateHolder.uiState.isPaused) {
            delay(1_000)
            stateHolder.onTick()
        }
    }

    RecitePage(
        uiState = uiState,
        onBack = { scope.launch { stateHolder.onBack(onBack) } },
        onSelectArticle = stateHolder::selectArticle,
        onOpenAddArticleDialog = stateHolder::openAddArticleDialog,
        onCloseAddArticleDialog = stateHolder::closeAddArticleDialog,
        onDraftArticleTitleChange = stateHolder::updateDraftArticleTitle,
        onDraftArticleContentChange = stateHolder::updateDraftArticleContent,
        onConfirmAddArticle = { scope.launch { stateHolder.confirmAddArticle() } },
        onDeleteCustomArticle = { article ->
            scope.launch { stateHolder.deleteCustomArticle(article) }
        },
        onStartRecording = { scope.launch { stateHolder.startRecording() } },
        onTogglePause = stateHolder::togglePause,
        onStopRecording = { scope.launch { stateHolder.stopRecording() } },
        onRestartRecording = { scope.launch { stateHolder.restartRecording() } },
        onToggleHint = stateHolder::toggleHint,
        onPreviousSegment = stateHolder::previousSegment,
        onNextSegment = stateHolder::nextSegment,
        onOpenFullText = stateHolder::openFullText,
        onCloseFullText = stateHolder::closeFullText,
        onRetry = stateHolder::retryCurrentArticle,
        onChooseOther = { scope.launch { stateHolder.chooseAnotherArticle() } }
    )
}
