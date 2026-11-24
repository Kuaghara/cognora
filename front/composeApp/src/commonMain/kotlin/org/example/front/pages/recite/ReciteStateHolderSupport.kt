package org.example.front.pages.recite

import org.example.front.model.ReciteArticleItem
import org.example.front.platform.ReciteAudioChunk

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

internal fun stableReciteActionKey(sessionId: String, action: String): String {
    val input = "recite|$action|$sessionId".encodeToByteArray()
    var hash = 0xcbf29ce484222325uL
    input.forEach { byte ->
        hash = (hash xor byte.toUByte().toULong()) * 0x100000001b3uL
    }
    return "recite-$action-${hash.toString(16)}"
}
