package com.eduapp.backen.api.dto

import kotlinx.serialization.Serializable

/** 拍照判题结果。字段与前端 PhotoAnalyzeResult 对齐（analysis 与 explanation 通常一致）。 */
@Serializable
data class PhotoAnalyzeResponse(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: String,
    val explanation: String,
    val standardAnswer: String? = null,
    val analysis: String? = null,
    val knowledgeTags: List<String> = emptyList()
)

/** 背诵检查结果。lowAccuracy 在 accuracy < 85 时为 true。 */
@Serializable
data class ReciteAnalyzeResponse(
    val accuracy: Double,
    val missingWords: List<String> = emptyList(),
    val wrongWords: List<String> = emptyList(),
    val suggestion: String,
    val lowAccuracy: Boolean
)
