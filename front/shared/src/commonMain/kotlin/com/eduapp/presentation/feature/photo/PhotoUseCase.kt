package com.eduapp.presentation.feature.photo

import com.eduapp.data.model.PhotoAnalyzeRequest
import com.eduapp.data.model.PhotoAnalyzeResult
import com.eduapp.data.model.SseStreamEvent
import com.eduapp.data.remote.AnalyzeApi

class PhotoUseCase(private val analyzeApi: AnalyzeApi) {
    suspend fun analyzePhoto(userId: Long, questionText: String, ocrText: String, standardAnswer: String?): Result<PhotoAnalyzeResult> =
        analyzeApi.analyzePhoto(PhotoAnalyzeRequest(userId = userId, questionText = questionText, ocrText = ocrText, standardAnswer = standardAnswer))

    suspend fun streamAnalyzePhoto(
        userId: Long, questionText: String, ocrText: String, standardAnswer: String?,
        onEvent: suspend (SseStreamEvent) -> Unit,
    ): Result<Unit> = analyzeApi.streamPhotoAnalyze(
        PhotoAnalyzeRequest(userId = userId, questionText = questionText, ocrText = ocrText, standardAnswer = standardAnswer),
        onEvent,
    )
}
