package com.eduapp.data.remote

import com.eduapp.data.model.RecommendationGenerateRequest
import com.eduapp.data.model.RecommendationItem

class RecommendationApi(private val httpClient: EduHttpClient) {
    suspend fun getRecommendations(userId: Long): Result<List<RecommendationItem>> =
        httpClient.get("/api/recommendations?userId=$userId")

    suspend fun generateRecommendations(request: RecommendationGenerateRequest): Result<List<RecommendationItem>> =
        httpClient.post("/api/recommendations/generate", request, RECOMMENDATION_GENERATE_TIMEOUT_MILLIS)

    suspend fun deleteRecommendationItem(userId: Long, itemId: Long): Result<Unit> =
        httpClient.delete("/api/recommendations/$itemId?userId=$userId")

    private companion object {
        const val RECOMMENDATION_GENERATE_TIMEOUT_MILLIS = 30_000L
    }
}
