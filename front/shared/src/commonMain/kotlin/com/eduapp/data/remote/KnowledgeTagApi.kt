package com.eduapp.data.remote

class KnowledgeTagApi(private val httpClient: EduHttpClient) {
    suspend fun getKnowledgeTags(userId: Long): Result<List<String>> = httpClient.get("/api/knowledge-tags?userId=$userId")
}
