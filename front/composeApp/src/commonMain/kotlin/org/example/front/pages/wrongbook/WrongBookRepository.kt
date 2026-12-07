package org.example.front.pages.wrongbook

import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.RecommendationItem
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookManualAddRequest
import org.example.front.model.WrongBookUpdateRequest
import org.example.front.network.EduApiClient

interface WrongBookRepository {
    suspend fun loadRecords(userId: Long): Result<List<WrongBookItem>>

    suspend fun loadKnowledgeTags(userId: Long): Result<List<String>>

    suspend fun loadRecommendations(userId: Long): Result<List<RecommendationItem>>

    suspend fun addManual(
        request: WrongBookManualAddRequest,
        idempotencyKey: String
    ): Result<WrongBookItem>

    suspend fun deleteRecord(userId: Long, itemId: Long): Result<Unit>

    suspend fun updateRecord(
        itemId: Long,
        request: WrongBookUpdateRequest
    ): Result<WrongBookItem>

    suspend fun generateRecommendations(
        request: RecommendationGenerateRequest
    ): Result<List<RecommendationItem>>

    suspend fun deleteRecommendation(userId: Long, itemId: Long): Result<Unit>
}

class EduApiWrongBookRepository(
    private val apiClient: EduApiClient
) : WrongBookRepository {
    override suspend fun loadRecords(userId: Long): Result<List<WrongBookItem>> {
        return apiClient.getWrongBook(userId)
    }

    override suspend fun loadKnowledgeTags(userId: Long): Result<List<String>> {
        return apiClient.getKnowledgeTags(userId)
    }

    override suspend fun loadRecommendations(userId: Long): Result<List<RecommendationItem>> {
        return apiClient.getRecommendations(userId)
    }

    override suspend fun addManual(
        request: WrongBookManualAddRequest,
        idempotencyKey: String
    ): Result<WrongBookItem> {
        return apiClient.addWrongBookManual(
            request = request,
            idempotencyKey = idempotencyKey,
        )
    }

    override suspend fun deleteRecord(userId: Long, itemId: Long): Result<Unit> {
        return apiClient.deleteWrongBookItem(userId = userId, itemId = itemId)
    }

    override suspend fun updateRecord(
        itemId: Long,
        request: WrongBookUpdateRequest
    ): Result<WrongBookItem> {
        return apiClient.updateWrongBookItem(itemId = itemId, request = request)
    }

    override suspend fun generateRecommendations(
        request: RecommendationGenerateRequest
    ): Result<List<RecommendationItem>> {
        // 幂等键由 EduApiClient 的网络层统一生成。
        return apiClient.generateRecommendations(request)
    }

    override suspend fun deleteRecommendation(userId: Long, itemId: Long): Result<Unit> {
        return apiClient.deleteRecommendationItem(userId = userId, itemId = itemId)
    }
}
