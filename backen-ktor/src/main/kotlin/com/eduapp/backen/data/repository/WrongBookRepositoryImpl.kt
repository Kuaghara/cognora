package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.data.database.WrongBookTable
import com.eduapp.backen.domain.model.WrongBookRow
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import java.time.LocalDateTime

/**
 * WrongBookRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 错题本的 CRUD 操作
 * - 错题去重合并（upsert：同题目同知识点累加错误次数）
 * - 优先级与备注的更新
 */
class WrongBookRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.WrongBookRepository {
    override fun findByUser(userId: Long): List<WrongBookRow> = transaction {
        WrongBookTable.selectAll().where { WrongBookTable.userId eq userId }.orderBy(WrongBookTable.updatedAt to SortOrder.DESC, WrongBookTable.id to SortOrder.DESC).map(::toRow)
    }

    override fun insert(userId: Long, spaceId: Long, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String, sourceRecordId: Long?, priority: Int): WrongBookRow = transaction {
        val now = LocalDateTime.now(clock)
        val id = (WrongBookTable.insert {
            it[WrongBookTable.userId] = userId
            it[WrongBookTable.spaceId] = EntityID(spaceId, LearningSpacesTable)
            it[WrongBookTable.sourceType] = "PHOTO"
            it[WrongBookTable.questionText] = questionText
            it[WrongBookTable.wrongAnswer] = wrongAnswer
            it[WrongBookTable.correctAnswer] = correctAnswer
            it[WrongBookTable.knowledgeTag] = knowledgeTag
            it[WrongBookTable.priority] = priority
            if (sourceRecordId != null) it[WrongBookTable.sourceRecordId] = sourceRecordId else it[WrongBookTable.sourceRecordId] = 0L
            it[WrongBookTable.errorCount] = 1
            it[WrongBookTable.createdAt] = now
            it[WrongBookTable.updatedAt] = now
        } get WrongBookTable.id).value
        findByIdInternal(id) ?: error("wrong_book row missing after insert: id=$id")
    }

    override fun update(itemId: Long, userId: Long, knowledgeTag: String?, priority: Int?, note: String?): WrongBookRow? = transaction {
        val now = LocalDateTime.now(clock)
        val affected = WrongBookTable.update({ (WrongBookTable.id eq itemId) and (WrongBookTable.userId eq userId) }) { stmt ->
            knowledgeTag?.let { stmt[WrongBookTable.knowledgeTag] = it }; priority?.let { stmt[WrongBookTable.priority] = it }
            note?.let { stmt[WrongBookTable.note] = it }; stmt[WrongBookTable.updatedAt] = now
        }
        if (affected <= 0) null else findByIdInternal(itemId)
    }

    override fun deleteByIdAndUser(itemId: Long, userId: Long): Boolean = transaction { WrongBookTable.deleteWhere { (WrongBookTable.id eq itemId) and (WrongBookTable.userId eq userId) } > 0 }

    override fun upsert(userId: Long, spaceId: Long, sourceType: String, questionText: String, wrongAnswer: String, correctAnswer: String, knowledgeTag: String, sourceRecordId: Long?): WrongBookRow = transaction {
        val now = LocalDateTime.now(clock)
        val existing = WrongBookTable.selectAll().where {
            (WrongBookTable.userId eq userId) and
            (WrongBookTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
            (WrongBookTable.questionText eq questionText) and
            (WrongBookTable.knowledgeTag eq knowledgeTag)
        }.limit(1).firstOrNull()
        if (existing != null) {
            val existingId = existing[WrongBookTable.id].value
            val nextCount = existing[WrongBookTable.errorCount] + 1
            WrongBookTable.update({ WrongBookTable.id eq existingId }) { stmt ->
                stmt[WrongBookTable.errorCount] = nextCount
                stmt[WrongBookTable.updatedAt] = now
            }
            findByIdInternal(existingId) ?: error("wrong_book row missing after update: id=$existingId")
        } else {
            val id = (WrongBookTable.insert {
                it[WrongBookTable.userId] = userId
                it[WrongBookTable.spaceId] = EntityID(spaceId, LearningSpacesTable)
                it[WrongBookTable.sourceType] = sourceType
                it[WrongBookTable.questionText] = questionText
                it[WrongBookTable.wrongAnswer] = wrongAnswer
                it[WrongBookTable.correctAnswer] = correctAnswer
                it[WrongBookTable.knowledgeTag] = knowledgeTag
                it[WrongBookTable.priority] = 3
                if (sourceRecordId != null) it[WrongBookTable.sourceRecordId] = sourceRecordId else it[WrongBookTable.sourceRecordId] = 0L
                it[WrongBookTable.errorCount] = 1
                it[WrongBookTable.createdAt] = now
                it[WrongBookTable.updatedAt] = now
            } get WrongBookTable.id).value
            findByIdInternal(id) ?: error("wrong_book row missing after insert: id=$id")
        }
    }

    private fun findByIdInternal(id: Long): WrongBookRow? = WrongBookTable.selectAll().where { WrongBookTable.id eq id }.limit(1).map(::toRow).firstOrNull()
    private fun toRow(row: ResultRow) = WrongBookRow(row[WrongBookTable.id].value, row[WrongBookTable.spaceId]?.value ?: 0L, row[WrongBookTable.sourceType], row[WrongBookTable.questionText], row[WrongBookTable.wrongAnswer], row[WrongBookTable.correctAnswer], row[WrongBookTable.knowledgeTag], row[WrongBookTable.priority], row[WrongBookTable.note], row[WrongBookTable.cleanedByAi], row[WrongBookTable.cleanConfidence], row[WrongBookTable.errorCount], row[WrongBookTable.updatedAt])
}
