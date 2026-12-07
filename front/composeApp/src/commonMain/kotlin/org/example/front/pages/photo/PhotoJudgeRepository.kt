package org.example.front.pages.photo

import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.PhotoOcrResult
import org.example.front.model.SseStreamEvent
import org.example.front.model.WrongBookAddRequest
import org.example.front.model.WrongBookItem
import org.example.front.network.EduApiClient

interface PhotoJudgeRepository {
    suspend fun recognizeOcr(
        imageBase64: String,
        mimeType: String = "image/jpeg"
    ): Result<PhotoOcrResult>

    suspend fun cleanupQuestionText(
        rawText: String,
        sourceRecordId: String
    ): Result<String>

    suspend fun streamAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>

    suspend fun streamJudge(
        request: PhotoJudgeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit>

    suspend fun addToWrongBook(request: WrongBookAddRequest): Result<WrongBookItem>
}

class EduApiPhotoJudgeRepository(
    private val apiClient: EduApiClient
) : PhotoJudgeRepository {
    override suspend fun recognizeOcr(
        imageBase64: String,
        mimeType: String
    ): Result<PhotoOcrResult> {
        return apiClient.recognizePhotoOcr(
            imageBase64 = imageBase64,
            mimeType = mimeType
        )
    }

    override suspend fun cleanupQuestionText(
        rawText: String,
        sourceRecordId: String
    ): Result<String> {
        return apiClient.cleanupWrongBookText(
            rawText = rawText,
            sourceRecordId = sourceRecordId,
            textKind = "QUESTION"
        )
    }

    override suspend fun streamAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return apiClient.streamPhotoAnalyze(request, onEvent)
    }

    override suspend fun streamJudge(
        request: PhotoJudgeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return apiClient.streamPhotoJudge(request, onEvent)
    }

    override suspend fun addToWrongBook(request: WrongBookAddRequest): Result<WrongBookItem> {
        return apiClient.addWrongBookFromPhoto(request)
    }
}
