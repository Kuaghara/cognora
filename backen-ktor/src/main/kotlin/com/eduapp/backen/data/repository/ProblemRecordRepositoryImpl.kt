package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.data.database.ProblemRecordsTable
import com.eduapp.backen.domain.model.ProblemRecordRow
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq
import java.time.Clock
import java.time.LocalDateTime

/**
 * ProblemRecordRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 题目记录插入与范围查询
 * - 存储题目文本、OCR 文本、标准答案、评分等完整判题数据
 */
class ProblemRecordRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.ProblemRecordRepository {
    override fun insert(userId: Long, spaceId: Long, questionText: String, ocrText: String, standardAnswer: String, isCorrect: Boolean, score: Int, errorType: String, explanation: String, knowledgeTags: List<String>): Long = transaction {
        ProblemRecordsTable.insert {
            it[ProblemRecordsTable.userId] = userId; it[ProblemRecordsTable.spaceId] = EntityID(spaceId, LearningSpacesTable); it[ProblemRecordsTable.questionText] = questionText; it[ProblemRecordsTable.ocrText] = ocrText; it[ProblemRecordsTable.standardAnswer] = standardAnswer; it[ProblemRecordsTable.isCorrect] = isCorrect; it[ProblemRecordsTable.score] = score; it[ProblemRecordsTable.errorType] = errorType; it[ProblemRecordsTable.explanation] = explanation; it[ProblemRecordsTable.knowledgeTagsJson] = JsonListCodec.encode(knowledgeTags); it[ProblemRecordsTable.createdAt] = LocalDateTime.now(clock)
        } get ProblemRecordsTable.id
    }.value

    override fun findByUserAndRange(userId: Long, spaceId: Long, start: LocalDateTime, end: LocalDateTime): List<ProblemRecordRow> = transaction {
        ProblemRecordsTable.selectAll().where { (ProblemRecordsTable.userId eq userId) and (ProblemRecordsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and (ProblemRecordsTable.createdAt greaterEq start) and (ProblemRecordsTable.createdAt lessEq end) }.orderBy(ProblemRecordsTable.createdAt to SortOrder.ASC).map { ProblemRecordRow(it[ProblemRecordsTable.id].value, it[ProblemRecordsTable.userId], it[ProblemRecordsTable.spaceId]?.value ?: 0L, it[ProblemRecordsTable.isCorrect], it[ProblemRecordsTable.score], it[ProblemRecordsTable.createdAt]) }
    }
}
