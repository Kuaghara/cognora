package com.eduapp.backen.service

enum class LearningSpacePreset {
    Postgrad,
    Cet,
    Custom
}

fun detectSpacePreset(spaceName: String): LearningSpacePreset {
    val normalized = spaceName.trim()
    return when {
        normalized.contains("考研") -> LearningSpacePreset.Postgrad
        normalized.contains("四六级") ||
            normalized.contains("四级") ||
            normalized.contains("六级") ||
            normalized.contains("CET", ignoreCase = true) -> LearningSpacePreset.Cet

        else -> LearningSpacePreset.Custom
    }
}

