package com.eduapp.data.remote

import com.eduapp.data.model.PhotoAnalyzeRequest
import com.eduapp.data.model.PhotoAnalyzeResult
import com.eduapp.data.model.ReciteAnalyzeRequest
import com.eduapp.data.model.ReciteAnalyzeResult
import com.eduapp.data.model.SseStreamEvent

class AnalyzeApi(private val httpClient: EduHttpClient) {
    suspend fun analyzePhoto(request: PhotoAnalyzeRequest): Result<PhotoAnalyzeResult> =
        httpClient.post("/api/analyze/photo", request, PHOTO_ANALYZE_TIMEOUT_MILLIS)

    suspend fun analyzeRecite(request: ReciteAnalyzeRequest): Result<ReciteAnalyzeResult> =
        httpClient.post("/api/analyze/recite", request)

    suspend fun streamPhotoAnalyze(request: PhotoAnalyzeRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit> =
        httpClient.streamPostEvents("/api/analyze/photo/stream", request, PHOTO_STREAM_TIMEOUT_MILLIS, onEvent)

    suspend fun streamReciteAnalyze(request: ReciteAnalyzeRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit> =
        httpClient.streamPostEvents("/api/analyze/recite/stream", request, RECITE_STREAM_TIMEOUT_MILLIS, onEvent)

    private companion object {
        const val PHOTO_ANALYZE_TIMEOUT_MILLIS = 70_000L
        const val PHOTO_STREAM_TIMEOUT_MILLIS = 90_000L
        const val RECITE_STREAM_TIMEOUT_MILLIS = 90_000L
    }
}
