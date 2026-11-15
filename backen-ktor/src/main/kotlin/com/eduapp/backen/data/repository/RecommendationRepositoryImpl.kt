package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.data.database.RecommendationsTable
import com.eduapp.backen.domain.model.RecommendationRow
import com.eduapp.backen.domain.model.RecommendationDraft
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import java.time.Clock
import java.time.LocalDateTime

/**
 * RecommendationRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 推荐题目的查询（按用户、按用户+空间）
 * - 推荐题目的批量替换与插入
 * - 推荐数量的溢出裁剪
 */
class RecommendationRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.RecommendationRepository {
    override fun findByUser(userId: Long): List<RecommendationRow> = transaction { RecommendationsTable.selectAll().where { RecommendationsTable.userId eq userId }.orderBy(RecommendationsTable.createdAt to SortOrder.DESC, RecommendationsTable.id to SortOrder.DESC).map(::toRow) }
    fun replaceForUser(userId: Long, spaceId: Long, drafts: List<RecommendationDraft>) = transaction {
        RecommendationsTable.deleteWhere { (RecommendationsTable.userId eq userId) and (RecommendationsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) }
        val now = LocalDateTime.now(clock)
        drafts.forEach { draft -> RecommendationsTable.insert { it[RecommendationsTable.userId] = draft.userId; it[RecommendationsTable.spaceId] = EntityID(spaceId, LearningSpacesTable); it[questionText] = draft.questionText; it[knowledgeTag] = draft.knowledgeTag; it[reason] = draft.reason; it[answerText] = draft.answerText; it[priority] = draft.priority; it[createdAt] = now } }
    }
    override fun insertBatchForUser(userId: Long, spaceId: Long, drafts: List<RecommendationDraft>): List<RecommendationRow> = transaction {
        if (drafts.isEmpty()) return@transaction emptyList()
        val now = LocalDateTime.now(clock)
        val ids = drafts.map { draft -> (RecommendationsTable.insert { it[RecommendationsTable.userId] = userId; it[RecommendationsTable.spaceId] = EntityID(spaceId, LearningSpacesTable); it[questionText] = draft.questionText; it[knowledgeTag] = draft.knowledgeTag; it[reason] = draft.reason; it[answerText] = draft.answerText; it[priority] = draft.priority.coerceIn(1, 4); it[createdAt] = now } get RecommendationsTable.id).value }
        ids.mapNotNull { id -> RecommendationsTable.selectAll().where { RecommendationsTable.id eq id }.limit(1).map(::toRow).firstOrNull() }.sortedWith(compareByDescending<RecommendationRow> { it.createdAt }.thenByDescending { it.id })
    }
    override fun deleteByIdAndUser(id: Long, userId: Long, spaceId: Long): Boolean = transaction { RecommendationsTable.deleteWhere { (RecommendationsTable.id eq id) and (RecommendationsTable.userId eq userId) and (RecommendationsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) } > 0 }
    override fun trimOverflow(userId: Long, spaceId: Long, maxRows: Int) = transaction {
        val overflow = (RecommendationsTable.selectAll().where { (RecommendationsTable.userId eq userId) and (RecommendationsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) }.count() - maxRows.coerceAtLeast(1)).toInt()
        if (overflow > 0) RecommendationsTable.selectAll().where { (RecommendationsTable.userId eq userId) and (RecommendationsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) }.orderBy(RecommendationsTable.createdAt to SortOrder.ASC, RecommendationsTable.id to SortOrder.ASC).limit(overflow).map { it[RecommendationsTable.id].value }.forEach { id -> RecommendationsTable.deleteWhere { RecommendationsTable.id eq id } }
    }
    override fun findByUser(userId: Long, spaceId: Long): List<RecommendationRow> = transaction { RecommendationsTable.selectAll().where { (RecommendationsTable.userId eq userId) and (RecommendationsTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) }.orderBy(RecommendationsTable.createdAt to SortOrder.DESC, RecommendationsTable.id to SortOrder.DESC).map(::toRow) }
    private fun toRow(row: ResultRow): RecommendationRow = RecommendationRow(row[RecommendationsTable.id].value, row[RecommendationsTable.spaceId]?.value ?: 0L, row[RecommendationsTable.questionText], row[RecommendationsTable.knowledgeTag], row[RecommendationsTable.reason], row[RecommendationsTable.answerText]?.trim()?.takeIf { it.isNotBlank() } ?: ANSWER_FALLBACK, row[RecommendationsTable.priority], row[RecommendationsTable.createdAt])
    private companion object { const val ANSWER_FALLBACK = "参考答案：请先复盘题干，再按步骤完成求解并核对结论。" }
}
