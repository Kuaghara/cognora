package com.eduapp.backen.repository

import com.eduapp.backen.domain.model.WrongBookSnapshot
import com.eduapp.backen.repository.tables.LearningSpacesTable
import com.eduapp.backen.repository.tables.WrongBookTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class WrongBookRepository(private val clock: Clock) {
    fun findByUser(userId: Long): List<WrongBookRow> = transaction {
        WrongBookTable.selectAll()
            .where { WrongBookTable.userId eq userId }
            .orderBy(
                WrongBookTable.updatedAt to SortOrder.DESC,
                WrongBookTable.id to SortOrder.DESC
            )
            .map(::toWrongBookRow)
    }

    fun upsert(snapshot: WrongBookSnapshot, spaceId: Long): WrongBookRow = transaction {
        val now = LocalDateTime.now(clock)
        val existing = WrongBookTable.selectAll().where {
            (WrongBookTable.userId eq snapshot.userId) and
                (WrongBookTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)) and
                (WrongBookTable.questionText eq snapshot.questionText) and
                (WrongBookTable.knowledgeTag eq snapshot.knowledgeTag)
        }.singleOrNull()

        val targetId = if (existing == null) {
            (WrongBookTable.insert {
                it[userId] = snapshot.userId
                it[WrongBookTable.spaceId] = org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable)
                it[sourceType] = snapshot.sourceType
                it[sourceRecordId] = snapshot.sourceRecordId
                it[questionText] = snapshot.questionText
                it[wrongAnswer] = snapshot.wrongAnswer
                it[correctAnswer] = snapshot.correctAnswer
                it[knowledgeTag] = snapshot.knowledgeTag
                it[priority] = snapshot.priority
                it[note] = snapshot.note
                it[cleanedByAi] = snapshot.cleanedByAi
                it[cleanConfidence] = snapshot.cleanConfidence
                it[errorCount] = snapshot.errorCount
                it[WrongBookTable.createdAt] = now
                it[WrongBookTable.updatedAt] = now
            } get WrongBookTable.id).value
        } else {
            WrongBookTable.update({ WrongBookTable.id eq existing[WrongBookTable.id] }) {
                it[sourceType] = snapshot.sourceType
                it[sourceRecordId] = snapshot.sourceRecordId
                it[wrongAnswer] = snapshot.wrongAnswer
                it[correctAnswer] = snapshot.correctAnswer
                it[cleanedByAi] = snapshot.cleanedByAi
                it[cleanConfidence] = snapshot.cleanConfidence
                it[errorCount] = existing[WrongBookTable.errorCount] + 1
                it[WrongBookTable.updatedAt] = now
            }
            existing[WrongBookTable.id].value
        }

        findById(targetId)
            ?: error("wrong_book row missing after upsert: id=$targetId")
    }

    fun findByUser(userId: Long, spaceId: Long): List<WrongBookRow> = transaction {
        WrongBookTable.selectAll()
            .where {
                (WrongBookTable.userId eq userId) and
                    (WrongBookTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
            }
            .orderBy(
                WrongBookTable.updatedAt to SortOrder.DESC,
                WrongBookTable.id to SortOrder.DESC
            )
            .map(::toWrongBookRow)
    }

    fun findByIdAndUser(id: Long, userId: Long, spaceId: Long): WrongBookRow? = transaction {
        WrongBookTable.selectAll()
            .where {
                (WrongBookTable.id eq id) and
                    (WrongBookTable.userId eq userId) and
                    (WrongBookTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
            }
            .limit(1)
            .map(::toWrongBookRow)
            .firstOrNull()
    }

    fun updatePartial(
        id: Long,
        userId: Long,
        spaceId: Long,
        updateKnowledgeTag: Boolean,
        knowledgeTag: String?,
        updatePriority: Boolean,
        priority: Int?,
        updateNote: Boolean,
        note: String?
    ): WrongBookRow? = transaction {
        val existing = WrongBookTable.selectAll()
            .where {
                (WrongBookTable.id eq id) and
                    (WrongBookTable.userId eq userId) and
                    (WrongBookTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
            }
            .limit(1)
            .singleOrNull()
            ?: return@transaction null

        if (!updateKnowledgeTag && !updatePriority && !updateNote) {
            return@transaction toWrongBookRow(existing)
        }

        val now = LocalDateTime.now(clock)
        WrongBookTable.update({ WrongBookTable.id eq id }) {
            if (updateKnowledgeTag && knowledgeTag != null) {
                it[WrongBookTable.knowledgeTag] = knowledgeTag
            }
            if (updatePriority && priority != null) {
                it[WrongBookTable.priority] = priority
            }
            if (updateNote) {
                it[WrongBookTable.note] = note
            }
            it[WrongBookTable.updatedAt] = now
        }
        findById(id)
    }

    fun deleteByIdAndUser(id: Long, userId: Long, spaceId: Long): Boolean = transaction {
        WrongBookTable.deleteWhere {
            (WrongBookTable.id eq id) and
                (WrongBookTable.userId eq userId) and
                (WrongBookTable.spaceId eq org.jetbrains.exposed.dao.id.EntityID(spaceId, LearningSpacesTable))
        } > 0
    }

    private fun findById(id: Long): WrongBookRow? {
        return WrongBookTable.selectAll()
            .where { WrongBookTable.id eq id }
            .limit(1)
            .map(::toWrongBookRow)
            .firstOrNull()
    }

    private fun toWrongBookRow(row: ResultRow): WrongBookRow {
        return WrongBookRow(
            id = row[WrongBookTable.id].value,
            spaceId = row[WrongBookTable.spaceId]?.value ?: 0L,
            sourceType = row[WrongBookTable.sourceType],
            questionText = row[WrongBookTable.questionText],
            wrongAnswer = row[WrongBookTable.wrongAnswer],
            correctAnswer = row[WrongBookTable.correctAnswer],
            knowledgeTag = row[WrongBookTable.knowledgeTag],
            priority = row[WrongBookTable.priority],
            note = row[WrongBookTable.note],
            cleanedByAi = row[WrongBookTable.cleanedByAi],
            cleanConfidence = row[WrongBookTable.cleanConfidence],
            errorCount = row[WrongBookTable.errorCount],
            updatedAt = row[WrongBookTable.updatedAt]
        )
    }
}
