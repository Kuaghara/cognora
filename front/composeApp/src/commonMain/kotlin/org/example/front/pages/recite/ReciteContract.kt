package org.example.front.pages.recite

import org.example.front.model.ReciteAnalyzeResult
import org.example.front.pages.common.stream.StreamSessionState

enum class ReciteStep {
    SelectArticle,
    Prepare,
    Recording,
    Result
}

data class ReciteArticle(
    val id: String,
    val title: String,
    val sourceLabel: String,
    val content: String,
    val remoteId: Long? = null,
    val isCustom: Boolean = false
)

data class ReciteUiState(
    val step: ReciteStep = ReciteStep.SelectArticle,
    val articles: List<ReciteArticle> = emptyList(),
    val selectedArticle: ReciteArticle? = null,
    val segments: List<String> = emptyList(),
    val currentSegmentIndex: Int = 0,
    val currentSegmentText: String = "",
    val showHintText: Boolean = true,
    val showFullTextDialog: Boolean = false,
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val elapsedSeconds: Int = 0,
    val micLevel: Float = 0f,
    val isSubmitting: Boolean = false,
    val streamState: StreamSessionState? = null,
    val result: ReciteAnalyzeResult? = null,
    val streamProgress: String? = null,
    val streamSuggestion: String = "",
    val liveTranscript: String = "",
    val isConfirming: Boolean = false,
    val isConfirmed: Boolean = false,
    val isAddingWrongBook: Boolean = false,
    val isGeneratingRecommendation: Boolean = false,
    val wrongBookActionDone: Boolean = false,
    val recommendationActionDone: Boolean = false,
    val candidateActionMessage: String? = null,
    val statusMessage: String? = null,
    val showAddArticleDialog: Boolean = false,
    val editingArticle: ReciteArticle? = null,
    val draftArticleTitle: String = "",
    val draftArticleContent: String = "",
    val addArticleError: String? = null,
    val isArticleLoading: Boolean = false,
    val isArticleMutating: Boolean = false,
    val deletingArticleId: String? = null
)

sealed interface ReciteUiIntent {
    data class Load(val force: Boolean = false) : ReciteUiIntent
    data object Back : ReciteUiIntent
    data class SelectArticle(val article: ReciteArticle) : ReciteUiIntent
    data object OpenAddArticleDialog : ReciteUiIntent
    data class OpenEditArticleDialog(val article: ReciteArticle) : ReciteUiIntent
    data object CloseAddArticleDialog : ReciteUiIntent
    data class DraftArticleTitleChanged(val value: String) : ReciteUiIntent
    data class DraftArticleContentChanged(val value: String) : ReciteUiIntent
    data object ConfirmAddArticle : ReciteUiIntent
    data class DeleteArticle(val article: ReciteArticle) : ReciteUiIntent
    data object StartRecording : ReciteUiIntent
    data object TogglePause : ReciteUiIntent
    data object StopRecording : ReciteUiIntent
    data object ConfirmResult : ReciteUiIntent
    data object CancelResult : ReciteUiIntent
    data object AddToWrongBook : ReciteUiIntent
    data object GenerateRecommendation : ReciteUiIntent
    data object CancelAnalysis : ReciteUiIntent
    data object RestartRecording : ReciteUiIntent
    data object ToggleHint : ReciteUiIntent
    data object PreviousSegment : ReciteUiIntent
    data object NextSegment : ReciteUiIntent
    data object OpenFullText : ReciteUiIntent
    data object CloseFullText : ReciteUiIntent
    data object Retry : ReciteUiIntent
    data object ChooseOther : ReciteUiIntent
}

sealed interface ReciteUiEffect {
    data object Exit : ReciteUiEffect
    data class ShowMessage(val message: String) : ReciteUiEffect
}

internal fun reduceReciteState(
    state: ReciteUiState,
    intent: ReciteUiIntent
): ReciteUiState {
    return when (intent) {
        is ReciteUiIntent.SelectArticle -> {
            val segments = splitIntoSegments(intent.article.content)
            state.copy(
                step = ReciteStep.Prepare,
                selectedArticle = intent.article,
                segments = segments,
                currentSegmentIndex = 0,
                currentSegmentText = segments.firstOrNull().orEmpty(),
                isRecording = false,
                isPaused = false,
                elapsedSeconds = 0,
                micLevel = 0f,
                isSubmitting = false,
                result = null,
                streamState = null,
                streamProgress = null,
                streamSuggestion = "",
                liveTranscript = "",
                isConfirming = false,
                isConfirmed = false,
                isAddingWrongBook = false,
                isGeneratingRecommendation = false,
                wrongBookActionDone = false,
                recommendationActionDone = false,
                candidateActionMessage = null,
                statusMessage = null
            )
        }

        ReciteUiIntent.OpenAddArticleDialog -> state.copy(
            showAddArticleDialog = true,
            editingArticle = null,
            draftArticleTitle = "",
            draftArticleContent = "",
            addArticleError = null
        )

        is ReciteUiIntent.OpenEditArticleDialog -> state.copy(
            showAddArticleDialog = true,
            editingArticle = intent.article,
            draftArticleTitle = intent.article.title,
            draftArticleContent = intent.article.content,
            addArticleError = null
        )

        ReciteUiIntent.CloseAddArticleDialog -> state.copy(
            showAddArticleDialog = false,
            editingArticle = null,
            addArticleError = null
        )

        is ReciteUiIntent.DraftArticleTitleChanged -> state.copy(
            draftArticleTitle = intent.value,
            addArticleError = null
        )

        is ReciteUiIntent.DraftArticleContentChanged -> state.copy(
            draftArticleContent = intent.value,
            addArticleError = null
        )

        ReciteUiIntent.ToggleHint -> state.copy(showHintText = !state.showHintText)
        ReciteUiIntent.OpenFullText -> state.copy(showFullTextDialog = true)
        ReciteUiIntent.CloseFullText -> state.copy(showFullTextDialog = false)
        ReciteUiIntent.PreviousSegment -> state.moveSegmentBy(-1)
        ReciteUiIntent.NextSegment -> state.moveSegmentBy(1)

        ReciteUiIntent.CancelAnalysis -> state.copy(
            isSubmitting = false,
            streamState = StreamSessionState.Cancelled,
            streamProgress = null,
            streamSuggestion = "",
            statusMessage = "已取消当前流式评测"
        )

        ReciteUiIntent.Retry -> if (state.selectedArticle == null) {
            state
        } else {
            state.copy(
                step = ReciteStep.Prepare,
                isRecording = false,
                isPaused = false,
                elapsedSeconds = 0,
                micLevel = 0f,
                isSubmitting = false,
                streamState = null,
                result = null,
                streamProgress = null,
                streamSuggestion = "",
                liveTranscript = "",
                isConfirming = false,
                isConfirmed = false,
                isAddingWrongBook = false,
                isGeneratingRecommendation = false,
                wrongBookActionDone = false,
                recommendationActionDone = false,
                candidateActionMessage = null,
                statusMessage = null
            )
        }

        ReciteUiIntent.ChooseOther -> state.copy(
            step = ReciteStep.SelectArticle,
            isRecording = false,
            isPaused = false,
            elapsedSeconds = 0,
            micLevel = 0f,
            selectedArticle = null,
            segments = emptyList(),
            currentSegmentIndex = 0,
            currentSegmentText = "",
            isSubmitting = false,
            streamState = null,
            result = null,
            streamProgress = null,
            streamSuggestion = "",
            liveTranscript = "",
            isConfirming = false,
            isConfirmed = false,
            isAddingWrongBook = false,
            isGeneratingRecommendation = false,
            wrongBookActionDone = false,
            recommendationActionDone = false,
            candidateActionMessage = null,
            statusMessage = null
        )

        ReciteUiIntent.ConfirmAddArticle -> {
            val title = state.draftArticleTitle.trim()
            val content = state.draftArticleContent.trim()
            when {
                title.isBlank() -> state.copy(addArticleError = "请输入文章标题")
                content.length < 20 -> state.copy(addArticleError = "文章内容至少 20 个字")
                else -> state.copy(addArticleError = null)
            }
        }

        is ReciteUiIntent.Load,
        ReciteUiIntent.Back,
        is ReciteUiIntent.DeleteArticle,
        ReciteUiIntent.StartRecording,
        ReciteUiIntent.TogglePause,
        ReciteUiIntent.StopRecording,
        ReciteUiIntent.ConfirmResult,
        ReciteUiIntent.CancelResult,
        ReciteUiIntent.AddToWrongBook,
        ReciteUiIntent.GenerateRecommendation,
        ReciteUiIntent.RestartRecording -> state
    }
}

private fun ReciteUiState.moveSegmentBy(offset: Int): ReciteUiState {
    if (segments.isEmpty()) return this
    val nextIndex = (currentSegmentIndex + offset).coerceIn(0, segments.lastIndex)
    return copy(
        currentSegmentIndex = nextIndex,
        currentSegmentText = segments[nextIndex]
    )
}
