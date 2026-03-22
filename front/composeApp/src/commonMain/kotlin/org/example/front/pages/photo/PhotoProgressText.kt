package org.example.front.pages.photo

internal fun localizePhotoProgressText(raw: String?): String? {
    val text = raw?.trim().orEmpty()
    if (text.isBlank()) return null

    val normalized = text.lowercase()
    if (normalized == "generate_explanation") {
        return "AI正在思考中"
    }

    val hasCjk = text.any { ch -> ch.code in 0x4E00..0x9FFF }
    val looksLikeStageToken = text.all { ch ->
        ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == ' ' || ch == ':' || ch == '.'
    }
    if (!hasCjk && looksLikeStageToken && text.length <= 48) {
        return "AI正在思考中"
    }

    return text
}
