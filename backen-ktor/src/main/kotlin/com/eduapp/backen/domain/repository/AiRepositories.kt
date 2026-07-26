package com.eduapp.backen.domain.repository

import com.eduapp.backen.domain.model.AssistantMessageRow
import com.eduapp.backen.domain.model.AssistantPersonaRow
import com.eduapp.backen.domain.model.ProblemRecordRow
import com.eduapp.backen.domain.model.ReciteRecordDetailRow
import com.eduapp.backen.domain.model.ReciteRecordRow
import java.time.LocalDateTime

/** 拍照判题记录仓储。 */
interface ProblemRecordRepository {
    fun insert(userId: Long, spaceId: Long, questionText: String, ocrText: String, standardAnswer: String, isCorrect: Boolean, score: Int, errorType: String, explanation: String, knowledgeTags: List<String>): Long
    fun findByUserAndRange(userId: Long, spaceId: Long, start: LocalDateTime, end: LocalDateTime): List<ProblemRecordRow>
}

/** 背诵记录仓储。 */
interface ReciteRecordRepository {
    fun insert(userId: Long, spaceId: Long, referenceText: String, recitedText: String, accuracy: Double, missingWords: List<String>, wrongWords: List<String>, suggestion: String): Long
    fun findRecentByUser(userId: Long, spaceId: Long, limit: Int): List<ReciteRecordDetailRow>
    fun findByUserAndRange(userId: Long, spaceId: Long, start: LocalDateTime, end: LocalDateTime): List<ReciteRecordRow>
}

/** 知识点掌握度仓储。 */
interface KnowledgeTagRepository {
    /** 对每个 tag：不存在则新建(wrongCount=1, mastery=0.6)，存在则 wrongCount+1 且 mastery=(1-wrongCount*0.08).coerceIn(0,1)。 */
    fun increaseWrongCount(userId: Long, tags: List<String>)
    /** 返回该用户 wrongCount>0 的标签名，按 wrongCount DESC, updatedAt DESC。 */
    fun listTagsByUser(userId: Long): List<String>
}

/** 助学团会话历史仓储。 */
interface AssistantHistoryRepository {
    fun findRecentByUser(userId: Long, limit: Int = 10): List<AssistantMessageRow>
    fun saveTurn(userId: Long, userMessage: String, assistantMessage: String, maxMessages: Int = 10)
}

/** 助学团人设仓储。 */
interface AssistantPersonaRepository {
    fun findByUserAndSpace(userId: Long, spaceId: Long): AssistantPersonaRow?
    /** 读取；若不存在则写入默认人设后返回（read-through）。 */
    fun getOrCreateDefault(userId: Long, spaceId: Long): AssistantPersonaRow
    fun upsert(userId: Long, spaceId: Long, assistantName: String, assistantAvatarKey: String, assistantBio: String): AssistantPersonaRow
}
