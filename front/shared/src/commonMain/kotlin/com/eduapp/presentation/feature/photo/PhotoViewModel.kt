package com.eduapp.presentation.feature.photo

import androidx.lifecycle.viewModelScope
import com.eduapp.data.model.SseStreamEvent
import com.eduapp.presentation.core.BaseMviViewModel
import com.eduapp.presentation.core.StreamSession
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class PhotoViewModel(private val photoUseCase: PhotoUseCase) :
    BaseMviViewModel<PhotoState, PhotoIntent, PhotoEffect>(PhotoState()) {

    private var streamJob: Job? = null

    override fun onIntent(intent: PhotoIntent) {
        when (intent) {
            is PhotoIntent.SetQuestion -> updateState { copy(questionText = intent.text) }
            is PhotoIntent.SetOcrText -> updateState { copy(ocrText = intent.text) }
            is PhotoIntent.SetStandardAnswer -> updateState { copy(standardAnswer = intent.text) }
            is PhotoIntent.Analyze -> analyze(intent.userId)
            PhotoIntent.CancelAnalysis -> cancel()
            PhotoIntent.DismissError -> updateState { copy(error = null) }
            PhotoIntent.Reset -> updateState { PhotoState() }
        }
    }

    private fun analyze(userId: Long) {
        val state = currentState()
        if (state.questionText.isBlank()) return
        updateState { copy(isAnalyzing = true, error = null, progressText = "正在分析...", streamContent = "", result = null) }

        val session = StreamSession(throttleWindowMs = 80L)
        streamJob = viewModelScope.launch {
            photoUseCase.streamAnalyzePhoto(userId, state.questionText, state.ocrText, state.standardAnswer.ifBlank { null }) { event ->
                if (event.isError) {
                    updateState { copy(isAnalyzing = false, error = event.error, progressText = null) }
                    throw IllegalStateException(event.error ?: "分析异常")
                }
                val update = session.consume(event)
                val content = session.fieldText("content")
                if (content.isNotBlank()) updateState { copy(streamContent = content) }
                update?.state?.let { /* track */ }
                if (!event.progress.isNullOrBlank()) updateState { copy(progressText = event.progress) }
            }.onSuccess {
                val finalContent = session.fieldText("content")
                updateState { copy(isAnalyzing = false, progressText = null, streamContent = finalContent) }
                emitEffect(PhotoEffect.AnalysisComplete)
            }.onFailure { e ->
                // Fallback: non-streaming
                photoUseCase.analyzePhoto(userId, state.questionText, state.ocrText, state.standardAnswer.ifBlank { null })
                    .onSuccess { r -> updateState { copy(result = r, isAnalyzing = false, progressText = null) } }
                    .onFailure { f -> updateState { copy(error = f.message, isAnalyzing = false, progressText = null) } }
            }
        }
    }

    private fun cancel() {
        streamJob?.cancel()
        updateState { copy(isAnalyzing = false, progressText = "已取消") }
    }
}
