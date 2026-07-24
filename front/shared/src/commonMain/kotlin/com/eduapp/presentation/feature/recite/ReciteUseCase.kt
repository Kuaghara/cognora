package com.eduapp.presentation.feature.recite

import com.eduapp.data.model.ReciteAnalyzeRequest
import com.eduapp.data.model.ReciteAnalyzeResult
import com.eduapp.data.model.SseStreamEvent
import com.eduapp.data.remote.AnalyzeApi
import com.eduapp.data.remote.ReciteArticleApi

class ReciteUseCase(
    private val articleApi: ReciteArticleApi,
    private val analyzeApi: AnalyzeApi,
) {
    suspend fun getArticles(userId: Long) = articleApi.getReciteArticles(userId)
    suspend fun analyzeRecite(userId: Long, standardText: String, asrText: String): Result<ReciteAnalyzeResult> =
        analyzeApi.analyzeRecite(ReciteAnalyzeRequest(userId = userId, standardText = standardText, asrText = asrText))

    suspend fun streamAnalyze(userId: Long, standardText: String, asrText: String, onEvent: suspend (SseStreamEvent) -> Unit): Result<Unit> =
        analyzeApi.streamReciteAnalyze(ReciteAnalyzeRequest(userId = userId, standardText = standardText, asrText = asrText), onEvent)
}
