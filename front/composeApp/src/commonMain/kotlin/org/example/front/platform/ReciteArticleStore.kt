package org.example.front.platform

import kotlinx.serialization.Serializable

@Serializable
data class CustomReciteArticleData(
    val id: String,
    val title: String,
    val content: String,
    val createdAt: Long
)

expect object ReciteArticleStore {
    fun load(userId: Long): List<CustomReciteArticleData>
    fun save(userId: Long, articles: List<CustomReciteArticleData>)
    fun clear(userId: Long)
}
