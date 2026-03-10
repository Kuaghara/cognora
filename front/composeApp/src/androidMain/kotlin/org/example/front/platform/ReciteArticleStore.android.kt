package org.example.front.platform

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

actual object ReciteArticleStore {
    private const val PREF_NAME = "edu_recite_articles"
    private const val KEY_PREFIX = "articles_"
    private val json = Json { ignoreUnknownKeys = true }

    actual fun load(userId: Long): List<CustomReciteArticleData> {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return emptyList()
        val key = KEY_PREFIX + userId
        val value = context.getSharedPreferences(PREF_NAME, 0).getString(key, null) ?: return emptyList()
        return runCatching { json.decodeFromString<List<CustomReciteArticleData>>(value) }.getOrElse { emptyList() }
    }

    actual fun save(userId: Long, articles: List<CustomReciteArticleData>) {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        val key = KEY_PREFIX + userId
        val value = json.encodeToString(articles)
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .putString(key, value)
            .apply()
    }

    actual fun clear(userId: Long) {
        val context = ActivityHolder.currentActivity?.applicationContext ?: return
        val key = KEY_PREFIX + userId
        context.getSharedPreferences(PREF_NAME, 0)
            .edit()
            .remove(key)
            .apply()
    }
}
