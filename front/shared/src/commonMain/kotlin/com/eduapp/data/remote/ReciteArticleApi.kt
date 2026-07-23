package com.eduapp.data.remote

import com.eduapp.data.model.ReciteArticleCreateRequest
import com.eduapp.data.model.ReciteArticleItem
import com.eduapp.data.model.ReciteArticleUpdateRequest

class ReciteArticleApi(private val httpClient: EduHttpClient) {
    suspend fun getReciteArticles(userId: Long): Result<List<ReciteArticleItem>> =
        httpClient.get("/api/recite/articles?userId=$userId")

    suspend fun createReciteArticle(request: ReciteArticleCreateRequest): Result<ReciteArticleItem> =
        httpClient.post("/api/recite/articles", request)

    suspend fun updateReciteArticle(articleId: Long, request: ReciteArticleUpdateRequest): Result<ReciteArticleItem> =
        httpClient.put("/api/recite/articles/$articleId", request)

    suspend fun deleteReciteArticle(articleId: Long, userId: Long): Result<Unit> =
        httpClient.delete("/api/recite/articles/$articleId?userId=$userId")
}
