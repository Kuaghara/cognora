package com.eduapp.backen.util

object TextCleaner {
    // 标点：ASCII 标点 + 常见中文标点 + 中文引号（‘’ 单引号，“” 双引号）
    private val punctuationRegex = Regex("[\\p{Punct}，。！？；：、（）【】《》‘’“”]")
    private val whitespaceRegex = Regex("\\s+")

    fun normalize(text: String): String {
        return text.lowercase()
            .replace(punctuationRegex, "")
            .replace(whitespaceRegex, "")
            .trim()
    }

    fun tokenize(text: String): List<String> {
        val normalized = text.trim().replace(Regex("\\s+"), " ")
        if (normalized.contains(" ")) {
            return normalized.split(" ").filter { it.isNotBlank() }
        }
        return normalized.map { it.toString() }.filter { it.isNotBlank() }
    }
}
