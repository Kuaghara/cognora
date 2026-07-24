package com.eduapp.presentation.feature.recite

import com.eduapp.data.model.ReciteArticleItem

data class ReciteState(
    val articles: List<ReciteArticleItem> = emptyList(),
    val selectedArticle: ReciteArticleItem? = null,
    val referenceText: String = "",
    val recognizedText: String = "",
    val resultAccuracy: Double? = null,
    val resultSuggestion: String = "",
    val resultMissing: List<String> = emptyList(),
    val resultWrong: List<String> = emptyList(),
    val isRecording: Boolean = false,
    val isAnalyzing: Boolean = false,
    val isLoadingArticles: Boolean = true,
    val progressText: String? = null,
    val error: String? = null,
)

sealed interface ReciteIntent {
    data class LoadArticles(val userId: Long) : ReciteIntent
    data class SelectArticle(val article: ReciteArticleItem) : ReciteIntent
    data class SetRecognizedText(val text: String) : ReciteIntent
    data object StartRecording : ReciteIntent
    data object StopRecording : ReciteIntent
    data class Analyze(val userId: Long) : ReciteIntent
    data object DismissError : ReciteIntent
}

sealed interface ReciteEffect {
    data class ShowSnackbar(val message: String) : ReciteEffect
}
