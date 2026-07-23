package com.eduapp.domain.repository

import com.eduapp.data.model.PhotoAnalyzeRequest
import com.eduapp.data.model.PhotoAnalyzeResult
import com.eduapp.data.model.ReciteAnalyzeRequest
import com.eduapp.data.model.ReciteAnalyzeResult
import com.eduapp.data.model.SseStreamEvent

interface AnalyzeRepository {
    suspend fun analyzePhoto(request: PhotoAnalyzeRequest): Result<PhotoAnalyzeResult>
    suspend fun analyzeRecite(request: ReciteAnalyzeRequest): Result<ReciteAnalyzeResult>
    suspend fun streamPhotoAnalyze(request: PhotoAnalyzeRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit>
    suspend fun streamReciteAnalyze(request: ReciteAnalyzeRequest, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit>
}
