package com.eduapp.presentation.feature.recite

import androidx.lifecycle.viewModelScope
import com.eduapp.presentation.core.BaseMviViewModel
import com.eduapp.presentation.core.StreamSession
import kotlinx.coroutines.launch

class ReciteViewModel(private val useCase: ReciteUseCase) :
    BaseMviViewModel<ReciteState, ReciteIntent, ReciteEffect>(ReciteState()) {

    override fun onIntent(intent: ReciteIntent) { when (intent) {
        is ReciteIntent.LoadArticles -> {
            updateState { copy(isLoadingArticles = true) }
            viewModelScope.launch {
                useCase.getArticles(intent.userId).onSuccess { a -> updateState { copy(articles = a, isLoadingArticles = false) } }
                    .onFailure { e -> updateState { copy(error = e.message, isLoadingArticles = false) } }
            }
        }
        is ReciteIntent.SelectArticle -> updateState {
            copy(selectedArticle = intent.article, referenceText = intent.article.content, resultAccuracy = null, resultSuggestion = "", resultMissing = emptyList(), resultWrong = emptyList())
        }
        is ReciteIntent.SetRecognizedText -> updateState { copy(recognizedText = intent.text) }
        ReciteIntent.StartRecording -> updateState { copy(isRecording = true, recognizedText = "", error = null) }
        ReciteIntent.StopRecording -> updateState { copy(isRecording = false) }
        is ReciteIntent.Analyze -> analyze(intent.userId)
        ReciteIntent.DismissError -> updateState { copy(error = null) }
    } }

    private fun analyze(userId: Long) {
        val state = currentState()
        if (state.referenceText.isBlank() || state.recognizedText.isBlank()) return
        updateState { copy(isAnalyzing = true, progressText = "正在分析...", error = null) }

        viewModelScope.launch {
            useCase.analyzeRecite(userId, state.referenceText, state.recognizedText).onSuccess { r ->
                updateState { copy(resultAccuracy = r.accuracy, resultSuggestion = r.suggestion, resultMissing = r.missingWords, resultWrong = r.wrongWords, isAnalyzing = false, progressText = null) }
            }.onFailure { e -> updateState { copy(error = e.message, isAnalyzing = false, progressText = null) } }
        }
    }
}
