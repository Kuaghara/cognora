package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable data class WrongBookItem(val id: Long, val sourceType: String = "photo", val questionText: String, val wrongAnswer: String, val correctAnswer: String, val knowledgeTag: String, val priority: Int = 3, val note: String? = null, val errorCount: Int, val updatedAt: String)
@Serializable data class WrongBookAddRequest(val userId: Long, val questionTextRaw: String, val wrongAnswerRaw: String, val correctAnswerRaw: String, val knowledgeTag: String? = null, val sourceRecordId: Long? = null, val priority: Int = 3)
@Serializable data class WrongBookUpdateRequest(val userId: Long, val knowledgeTag: String? = null, val priority: Int? = null, val note: String? = null)
