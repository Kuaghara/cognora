package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.ReciteArticlesTable
import com.eduapp.backen.domain.model.ReciteArticleRow
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import java.time.LocalDateTime

/**
 * ReciteArticleRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 背诵文章的 CRUD（按用户查询、创建、更新、软删除）
 * - 内置文章与用户自建文章的区分支持
 */
class ReciteArticleRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.ReciteArticleRepository {
    override fun listByUser(userId: Long): List<ReciteArticleRow> = transaction {
        ReciteArticlesTable.selectAll().where { (ReciteArticlesTable.userId eq userId) and (ReciteArticlesTable.isDeleted eq false) }
            .orderBy(ReciteArticlesTable.createdAt to SortOrder.DESC, ReciteArticlesTable.id to SortOrder.DESC).map(::toRow)
    }

    override fun create(userId: Long, spaceId: Long, title: String, content: String, isBuiltin: Boolean, sourceLabel: String): ReciteArticleRow = transaction {
        val now = LocalDateTime.now(clock)
        val id = (ReciteArticlesTable.insert {
            it[ReciteArticlesTable.userId] = userId; it[ReciteArticlesTable.spaceId] = spaceId
            it[ReciteArticlesTable.title] = title; it[ReciteArticlesTable.content] = content
            it[ReciteArticlesTable.sourceLabel] = sourceLabel; it[ReciteArticlesTable.isBuiltin] = isBuiltin
            it[ReciteArticlesTable.isDeleted] = false; it[ReciteArticlesTable.createdAt] = now; it[ReciteArticlesTable.updatedAt] = now
        } get ReciteArticlesTable.id).value
        findByIdInternal(id) ?: error("recite_articles row missing: id=$id")
    }

    override fun update(articleId: Long, userId: Long, title: String, content: String): ReciteArticleRow? = transaction {
        val now = LocalDateTime.now(clock)
        val affected = ReciteArticlesTable.update({ (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.userId eq userId) and (ReciteArticlesTable.isDeleted eq false) }) {
            it[ReciteArticlesTable.title] = title; it[ReciteArticlesTable.content] = content; it[ReciteArticlesTable.updatedAt] = now
        }
        if (affected <= 0) null else findByIdInternal(articleId)
    }

    override fun deleteByIdAndUser(articleId: Long, userId: Long): Boolean = transaction {
        ReciteArticlesTable.update({ (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.userId eq userId) and (ReciteArticlesTable.isDeleted eq false) }) {
            it[ReciteArticlesTable.isDeleted] = true; it[ReciteArticlesTable.updatedAt] = LocalDateTime.now(clock)
        } > 0
    }

    private fun findByIdInternal(id: Long): ReciteArticleRow? = ReciteArticlesTable.selectAll().where { ReciteArticlesTable.id eq id }.limit(1).map(::toRow).firstOrNull()
    private fun toRow(row: ResultRow) = ReciteArticleRow(row[ReciteArticlesTable.id].value, row[ReciteArticlesTable.userId], row[ReciteArticlesTable.spaceId]?.value ?: 0L, row[ReciteArticlesTable.title], row[ReciteArticlesTable.content], row[ReciteArticlesTable.sourceLabel], row[ReciteArticlesTable.isBuiltin], row[ReciteArticlesTable.isDeleted], row[ReciteArticlesTable.createdAt], row[ReciteArticlesTable.updatedAt])
}
