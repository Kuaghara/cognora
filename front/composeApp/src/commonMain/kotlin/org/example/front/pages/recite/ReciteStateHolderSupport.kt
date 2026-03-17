package org.example.front.pages.recite

import org.example.front.model.ReciteArticleItem
import org.example.front.network.EduApiClient
import org.example.front.platform.CustomReciteArticleData
import org.example.front.platform.ReciteArticleStore

internal fun splitIntoSegments(text: String): List<String> {
    val normalized = text
        .replace("\r", "")
        .replace("\n", "")
        .trim()
    if (normalized.isBlank()) return emptyList()

    val raw = normalized
        .split(Regex("(?<=[，。！？；])"))
        .map { it.trim() }
        .filter { it.isNotBlank() }

    if (raw.isEmpty()) return listOf(normalized.take(100))

    val merged = mutableListOf<String>()
    val maxLength = 110
    var bucket = ""
    raw.forEach { piece ->
        if ((bucket + piece).length > maxLength && bucket.isNotBlank()) {
            merged += bucket
            bucket = piece
        } else {
            bucket += piece
        }
    }
    if (bucket.isNotBlank()) merged += bucket
    return merged
}

internal fun buildDefaultArticles(): List<ReciteArticle> {
    return listOf(
        ReciteArticle(
            id = "chushibiao_1",
            title = "出师表（节选）",
            sourceLabel = "九年级语文",
            content = "先帝创业未半而中道崩殂，今天下三分，益州疲弊，此诚危急存亡之秋也。然侍卫之臣不懈于内，忠志之士忘身于外者，盖追先帝之殊遇，欲报之于陛下也。"
        ),
        ReciteArticle(
            id = "yuelouji_1",
            title = "岳阳楼记（节选）",
            sourceLabel = "九年级语文",
            content = "庆历四年春，滕子京谪守巴陵郡。越明年，政通人和，百废具兴，乃重修岳阳楼，增其旧制，刻唐贤今人诗赋于其上。属予作文以记之。"
        ),
        ReciteArticle(
            id = "mulan_1",
            title = "木兰诗（节选）",
            sourceLabel = "七年级语文",
            content = "唧唧复唧唧，木兰当户织。不闻机杼声，唯闻女叹息。问女何所思，问女何所忆。女亦无所思，女亦无所忆。昨夜见军帖，可汗大点兵。"
        )
    )
}

internal fun mergeArticles(
    defaults: List<ReciteArticle>,
    customs: List<ReciteArticle>
): List<ReciteArticle> {
    if (customs.isEmpty()) return defaults
    return defaults + customs.sortedByDescending { articleSortSeed(it) }
}

internal fun loadLocalCustomArticles(userId: Long): List<CustomReciteArticleData> {
    return ReciteArticleStore.load(userId)
        .sortedByDescending { it.createdAt }
}

internal data class LocalMigrationResult(
    val syncedCount: Int,
    val failedCount: Int
)

internal suspend fun migrateLocalArticlesIfNeeded(
    userId: Long,
    apiClient: EduApiClient,
    locals: List<CustomReciteArticleData>,
    remoteCustoms: List<ReciteArticle>
): LocalMigrationResult {
    if (locals.isEmpty()) return LocalMigrationResult(syncedCount = 0, failedCount = 0)

    val remoteKeys = remoteCustoms
        .map { articleKey(it.title, it.content) }
        .toHashSet()

    val needSync = locals.filter { articleKey(it.title, it.content) !in remoteKeys }
    if (needSync.isEmpty()) {
        ReciteArticleStore.clear(userId)
        return LocalMigrationResult(syncedCount = 0, failedCount = 0)
    }

    var syncedCount = 0
    val failed = mutableListOf<CustomReciteArticleData>()

    needSync.forEach { local ->
        val result = apiClient.createReciteArticle(
            userId = userId,
            title = local.title,
            content = local.content
        )
        if (result.isSuccess) {
            syncedCount += 1
        } else {
            failed += local
        }
    }

    if (failed.isEmpty()) {
        ReciteArticleStore.clear(userId)
    } else {
        ReciteArticleStore.save(userId, failed)
    }

    return LocalMigrationResult(
        syncedCount = syncedCount,
        failedCount = failed.size
    )
}

internal fun CustomReciteArticleData.toUiLocalCustomArticle(): ReciteArticle {
    return ReciteArticle(
        id = id,
        title = title,
        sourceLabel = "自定义",
        content = content,
        remoteId = null,
        isCustom = true
    )
}

internal fun ReciteArticleItem.toUiCustomArticle(): ReciteArticle {
    return ReciteArticle(
        id = "remote_$id",
        title = title,
        sourceLabel = "自定义",
        content = content,
        remoteId = id,
        isCustom = true
    )
}

private fun articleSortSeed(article: ReciteArticle): Long {
    if (article.remoteId != null) return article.remoteId
    return article.id.substringAfter("custom_").toLongOrNull() ?: Long.MIN_VALUE
}

private fun articleKey(title: String, content: String): String {
    return "${title.trim()}|${content.trim()}"
}
