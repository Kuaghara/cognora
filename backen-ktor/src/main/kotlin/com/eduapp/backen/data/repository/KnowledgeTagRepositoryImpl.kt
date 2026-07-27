package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.KnowledgeTagsTable
import com.eduapp.backen.domain.repository.KnowledgeTagRepository
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greater
import java.time.Clock
import java.time.LocalDateTime

/**
 * KnowledgeTagRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 知识点标签的错题计数递增（创建或更新）
 * - 掌握度自动衰减计算
 * - 按用户列出所有有错题的知识点
 */
class KnowledgeTagRepositoryImpl(private val clock: Clock) : KnowledgeTagRepository {

    override fun increaseWrongCount(userId: Long, tags: List<String>) {
        val normalizedTags = tags.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (normalizedTags.isEmpty()) return
        transaction {
            val now = LocalDateTime.now(clock)
            for (tag in normalizedTags) {
                val existing = KnowledgeTagsTable.selectAll()
                    .where { (KnowledgeTagsTable.userId eq userId) and (KnowledgeTagsTable.knowledgeTag eq tag) }
                    .limit(1).firstOrNull()
                if (existing == null) {
                    KnowledgeTagsTable.insert {
                        it[KnowledgeTagsTable.userId] = userId
                        it[KnowledgeTagsTable.knowledgeTag] = tag
                        it[wrongCount] = 1
                        it[masteryLevel] = 0.6
                        it[createdAt] = now
                        it[updatedAt] = now
                    }
                } else {
                    val newCount = existing[KnowledgeTagsTable.wrongCount] + 1
                    val newMastery = (1.0 - newCount * 0.08).coerceIn(0.0, 1.0)
                    KnowledgeTagsTable.update({ (KnowledgeTagsTable.userId eq userId) and (KnowledgeTagsTable.knowledgeTag eq tag) }) {
                        it[wrongCount] = newCount
                        it[masteryLevel] = newMastery
                        it[updatedAt] = now
                    }
                }
            }
        }
    }

    override fun listTagsByUser(userId: Long): List<String> = transaction {
        KnowledgeTagsTable.selectAll()
            .where { (KnowledgeTagsTable.userId eq userId) and (KnowledgeTagsTable.wrongCount greater 0) }
            .orderBy(KnowledgeTagsTable.wrongCount to SortOrder.DESC, KnowledgeTagsTable.updatedAt to SortOrder.DESC)
            .map { it[KnowledgeTagsTable.knowledgeTag] }
    }
}
