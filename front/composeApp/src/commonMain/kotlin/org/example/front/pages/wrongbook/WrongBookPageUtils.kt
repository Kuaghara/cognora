package org.example.front.pages.wrongbook

import androidx.compose.animation.ContentTransform
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith

internal fun compactTime(raw: String): String {
    val normalized = raw.replace('T', ' ')
    return if (normalized.length > 16) normalized.take(16) else normalized
}

internal fun parseKnowledgeTags(raw: String): List<String> {
    return raw
        .split(Regex("[、,，;；\\s]+"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .distinct()
}

internal fun normalizeKnowledgeTagsForSave(input: String, fallback: String): String {
    val parsed = parseKnowledgeTags(input)
    if (parsed.isNotEmpty()) {
        return parsed.joinToString("、")
    }

    val fallbackParsed = parseKnowledgeTags(fallback)
    if (fallbackParsed.isNotEmpty()) {
        return fallbackParsed.joinToString("、")
    }

    return fallback.trim().ifBlank { "未分类" }
}

internal fun wrongBookTabSlideTransition(
    initialTab: WrongBookTab,
    targetTab: WrongBookTab
): ContentTransform {
    val isForward = targetTab.ordinal >= initialTab.ordinal
    return if (isForward) {
        slideInHorizontally(initialOffsetX = { it }) + fadeIn() togetherWith
            slideOutHorizontally(targetOffsetX = { -it / 3 }) + fadeOut()
    } else {
        slideInHorizontally(initialOffsetX = { -it }) + fadeIn() togetherWith
            slideOutHorizontally(targetOffsetX = { it / 3 }) + fadeOut()
    }
}
