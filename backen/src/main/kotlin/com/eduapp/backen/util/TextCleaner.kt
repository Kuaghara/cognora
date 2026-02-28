package com.eduapp.backen.util

object TextCleaner {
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

