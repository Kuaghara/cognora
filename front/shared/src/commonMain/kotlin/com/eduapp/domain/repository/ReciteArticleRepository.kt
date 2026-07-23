package com.eduapp.domain.repository

import com.eduapp.data.model.ReciteArticleCreateRequest
import com.eduapp.data.model.ReciteArticleItem
import com.eduapp.data.model.ReciteArticleUpdateRequest

interface ReciteArticleRepository {
    suspend fun getReciteArticles(userId: Long): Result<List<ReciteArticleItem>>
    suspend fun createReciteArticle(request: ReciteArticleCreateRequest): Result<ReciteArticleItem>
    suspend fun updateReciteArticle(articleId: Long, request: ReciteArticleUpdateRequest): Result<ReciteArticleItem>
    suspend fun deleteReciteArticle(articleId: Long, userId: Long): Result<Unit>
}
