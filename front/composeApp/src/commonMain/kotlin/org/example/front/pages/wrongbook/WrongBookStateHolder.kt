package org.example.front.pages.wrongbook

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import org.example.front.network.EduApiClient

class WrongBookStateHolder(
    private val apiClient: EduApiClient
) {
    suspend fun load(userId: Long): WrongBookUiState = coroutineScope {
        if (userId <= 0L) {
            return@coroutineScope WrongBookUiState.Error("请先登录后查看错题本")
        }

        val recordsDeferred = async { apiClient.getWrongBook(userId) }
        val knowledgeTagsDeferred = async { apiClient.getKnowledgeTags(userId) }
        val recommendationsDeferred = async { apiClient.getRecommendations(userId) }

        val recordsResult = recordsDeferred.await()
        val knowledgeTagsResult = knowledgeTagsDeferred.await()
        val recommendationsResult = recommendationsDeferred.await()

        val errors = buildList {
            recordsResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("错题记录：$it") }
            knowledgeTagsResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("知识点标签：$it") }
            recommendationsResult.exceptionOrNull()?.message
                ?.takeIf { it.isNotBlank() }
                ?.let { add("推荐题：$it") }
        }

        if (errors.size == 3) {
            return@coroutineScope WrongBookUiState.Error("错题本数据加载失败，请检查网络或后端服务")
        }

        val notice = if (errors.isNotEmpty()) {
            "部分数据加载失败：${errors.joinToString("；")}"
        } else {
            null
        }

        WrongBookUiState.Success(
            snapshot = WrongBookSnapshot(
                records = recordsResult.getOrElse { emptyList() },
                recommendations = recommendationsResult.getOrElse { emptyList() },
                availableKnowledgeTags = knowledgeTagsResult.getOrElse { emptyList() },
                syncNotice = notice
            )
        )
    }
}
