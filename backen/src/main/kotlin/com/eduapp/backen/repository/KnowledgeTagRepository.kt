package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.KnowledgeTagsTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class KnowledgeTagRepository(private val clock: Clock) {
    fun listByUser(userId: Long): List<String> = transaction {
        KnowledgeTagsTable
            .selectAll()
            .where {
                (KnowledgeTagsTable.userId eq userId) and
                    (KnowledgeTagsTable.wrongCount greater 0)
            }
            .orderBy(KnowledgeTagsTable.wrongCount, SortOrder.DESC)
            .orderBy(KnowledgeTagsTable.updatedAt, SortOrder.DESC)
            .map { it[KnowledgeTagsTable.knowledgeTag] }
    }

    fun increaseWrongCount(userId: Long, tags: List<String>) {
        transaction {
            tags.distinct().forEach { tag ->
                val now = LocalDateTime.now(clock)
                val existing = KnowledgeTagsTable.selectAll().where {
                    (KnowledgeTagsTable.userId eq userId) and (KnowledgeTagsTable.knowledgeTag eq tag)
                }.singleOrNull()

                if (existing == null) {
                    KnowledgeTagsTable.insert {
                        it[KnowledgeTagsTable.userId] = userId
                        it[knowledgeTag] = tag
                        it[masteryLevel] = 0.6
                        it[wrongCount] = 1
                        it[KnowledgeTagsTable.createdAt] = now
                        it[KnowledgeTagsTable.updatedAt] = now
                    }
                } else {
                    val wrongCount = existing[KnowledgeTagsTable.wrongCount] + 1
                    val mastery = (1.0 - wrongCount * 0.08).coerceIn(0.0, 1.0)
                    KnowledgeTagsTable.update({ KnowledgeTagsTable.id eq existing[KnowledgeTagsTable.id] }) {
                        it[KnowledgeTagsTable.wrongCount] = wrongCount
                        it[masteryLevel] = mastery
                        it[KnowledgeTagsTable.updatedAt] = now
                    }
                }
            }
        }
    }
}
