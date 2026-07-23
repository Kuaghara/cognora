package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable data class PhotoAnalyzeRequest(val userId: Long, val questionText: String, val ocrText: String, val standardAnswer: String? = null)
@Serializable data class ReciteAnalyzeRequest(val userId: Long, val standardText: String, val asrText: String)
@Serializable data class ReciteArticleItem(val id: Long, val userId: Long, val title: String, val content: String, val createdAt: String, val updatedAt: String)
@Serializable data class ReciteArticleCreateRequest(val userId: Long, val title: String, val content: String)
@Serializable data class ReciteArticleUpdateRequest(val userId: Long, val title: String, val content: String)
@Serializable data class PhotoAnalyzeResult(val isCorrect: Boolean, val score: Int, val errorType: String, val explanation: String, val standardAnswer: String? = null, val analysis: String? = null, val knowledgeTags: List<String>)
@Serializable data class ReciteAnalyzeResult(val accuracy: Double, val missingWords: List<String>, val wrongWords: List<String>, val suggestion: String)
