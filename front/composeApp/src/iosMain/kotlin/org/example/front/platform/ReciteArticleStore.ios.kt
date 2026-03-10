package org.example.front.platform

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import platform.Foundation.NSUserDefaults

actual object ReciteArticleStore {
    private const val KEY_PREFIX = "edu_recite_articles_"
    private val json = Json { ignoreUnknownKeys = true }

    actual fun load(userId: Long): List<CustomReciteArticleData> {
        val key = KEY_PREFIX + userId
        val value = NSUserDefaults.standardUserDefaults.stringForKey(key) ?: return emptyList()
        return runCatching { json.decodeFromString<List<CustomReciteArticleData>>(value) }.getOrElse { emptyList() }
    }

    actual fun save(userId: Long, articles: List<CustomReciteArticleData>) {
        val key = KEY_PREFIX + userId
        val value = json.encodeToString(articles)
        NSUserDefaults.standardUserDefaults.setObject(value, forKey = key)
    }

    actual fun clear(userId: Long) {
        val key = KEY_PREFIX + userId
        NSUserDefaults.standardUserDefaults.removeObjectForKey(key)
    }
}
