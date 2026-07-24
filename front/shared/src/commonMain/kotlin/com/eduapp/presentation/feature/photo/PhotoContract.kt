package com.eduapp.presentation.feature.photo

import com.eduapp.data.model.PhotoAnalyzeResult

data class PhotoState(
    val questionText: String = "",
    val ocrText: String = "",
    val standardAnswer: String = "",
    val result: PhotoAnalyzeResult? = null,
    val isAnalyzing: Boolean = false,
    val progressText: String? = null,
    val streamContent: String = "",
    val error: String? = null,
)

sealed interface PhotoIntent {
    data class SetQuestion(val text: String) : PhotoIntent
    data class SetOcrText(val text: String) : PhotoIntent
    data class SetStandardAnswer(val text: String) : PhotoIntent
    data class Analyze(val userId: Long) : PhotoIntent
    data object CancelAnalysis : PhotoIntent
    data object DismissError : PhotoIntent
    data object Reset : PhotoIntent
}

sealed interface PhotoEffect {
    data class ShowSnackbar(val message: String) : PhotoEffect
    data object AnalysisComplete : PhotoEffect
}
