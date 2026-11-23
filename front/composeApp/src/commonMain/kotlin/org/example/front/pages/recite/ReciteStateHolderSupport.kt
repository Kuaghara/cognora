package org.example.front.pages.recite

import org.example.front.model.ReciteArticleItem
import org.example.front.network.EduApiClient
import org.example.front.platform.CustomReciteArticleData
import org.example.front.platform.ReciteAudioChunk
import org.example.front.platform.ReciteArticleStore

internal fun buildWavFromChunks(chunks: List<ReciteAudioChunk>): ByteArray? {
    val usable = chunks.filter { it.pcm16.isNotEmpty() }
    if (usable.isEmpty()) return null
    val sampleRate = usable.first().sampleRateHz
    val channels = usable.first().channels
    if (sampleRate <= 0 || channels <= 0) return null
    if (usable.any { it.sampleRateHz != sampleRate || it.channels != channels }) return null

    val totalPcmBytes = usable.sumOf { it.pcm16.size }
    val output = ByteArray(44 + totalPcmBytes)
    var cursor = 0
    fun writeAscii(value: String) {
        value.forEach { output[cursor++] = it.code.toByte() }
    }
    fun writeIntLE(value: Int) {
        output[cursor++] = (value and 0xff).toByte()
        output[cursor++] = ((value ushr 8) and 0xff).toByte()
        output[cursor++] = ((value ushr 16) and 0xff).toByte()
        output[cursor++] = ((value ushr 24) and 0xff).toByte()
    }
    fun writeShortLE(value: Int) {
        output[cursor++] = (value and 0xff).toByte()
        output[cursor++] = ((value ushr 8) and 0xff).toByte()
    }

    val byteRate = sampleRate * channels * 2
    writeAscii("RIFF")
    writeIntLE(36 + totalPcmBytes)
    writeAscii("WAVE")
    writeAscii("fmt ")
    writeIntLE(16)
    writeShortLE(1)
    writeShortLE(channels)
    writeIntLE(sampleRate)
    writeIntLE(byteRate)
    writeShortLE(channels * 2)
    writeShortLE(16)
    writeAscii("data")
    writeIntLE(totalPcmBytes)
    usable.forEach { chunk ->
        chunk.pcm16.copyInto(output, destinationOffset = cursor)
        cursor += chunk.pcm16.size
    }
    return output
}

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

internal fun buildDefaultArticles(): List<ReciteArticle> = emptyList()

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
