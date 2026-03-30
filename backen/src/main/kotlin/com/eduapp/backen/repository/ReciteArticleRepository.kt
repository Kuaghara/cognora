package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.ReciteArticlesTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class ReciteArticleRepository(private val clock: Clock) {
    fun findVisibleByUser(userId: Long, spaceId: Long): List<ReciteArticleRow> = transaction {
        ReciteArticlesTable.selectAll()
            .where {
                (ReciteArticlesTable.userId eq userId) and
                    (ReciteArticlesTable.spaceId eq spaceId) and
                    (ReciteArticlesTable.isDeleted eq false) and
                    (ReciteArticlesTable.isBuiltin eq false)
            }
            .orderBy(
                ReciteArticlesTable.createdAt to SortOrder.DESC,
                ReciteArticlesTable.id to SortOrder.DESC
            )
            .map(::toReciteArticleRow)
    }

    fun findById(articleId: Long): ReciteArticleRow? = transaction {
        ReciteArticlesTable.selectAll()
            .where { (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.isDeleted eq false) }
            .limit(1)
            .map(::toReciteArticleRow)
            .firstOrNull()
    }

    fun insert(
        userId: Long,
        spaceId: Long,
        title: String,
        content: String,
        sourceLabel: String,
        isBuiltin: Boolean
    ): ReciteArticleRow = transaction {
        val now = LocalDateTime.now(clock)
        val id = (ReciteArticlesTable.insert {
            it[ReciteArticlesTable.userId] = userId
            it[ReciteArticlesTable.spaceId] = spaceId
            it[ReciteArticlesTable.title] = title
            it[ReciteArticlesTable.content] = content
            it[ReciteArticlesTable.sourceLabel] = sourceLabel
            it[ReciteArticlesTable.isBuiltin] = isBuiltin
            it[ReciteArticlesTable.isDeleted] = false
            it[ReciteArticlesTable.createdAt] = now
            it[ReciteArticlesTable.updatedAt] = now
        } get ReciteArticlesTable.id).value

        ReciteArticlesTable.selectAll()
            .where { ReciteArticlesTable.id eq id }
            .limit(1)
            .map(::toReciteArticleRow)
            .first()
    }

    fun insertBuiltins(
        userId: Long,
        spaceId: Long,
        articles: List<Pair<String, String>>,
        sourceLabel: String
    ) {
        transaction {
            val now = LocalDateTime.now(clock)
            ReciteArticlesTable.batchInsert(articles, shouldReturnGeneratedValues = false) { article ->
                this[ReciteArticlesTable.userId] = userId
                this[ReciteArticlesTable.spaceId] = spaceId
                this[ReciteArticlesTable.title] = article.first
                this[ReciteArticlesTable.content] = article.second
                this[ReciteArticlesTable.sourceLabel] = sourceLabel
                this[ReciteArticlesTable.isBuiltin] = true
                this[ReciteArticlesTable.isDeleted] = false
                this[ReciteArticlesTable.createdAt] = now
                this[ReciteArticlesTable.updatedAt] = now
            }
        }
    }

    fun countBuiltinsByUser(userId: Long): Long = transaction {
        ReciteArticlesTable.selectAll()
            .where {
                (ReciteArticlesTable.userId eq userId) and
                    (ReciteArticlesTable.isBuiltin eq true) and
                    (ReciteArticlesTable.isDeleted eq false)
            }
            .count()
    }

    fun update(articleId: Long, title: String, content: String): ReciteArticleRow? = transaction {
        val now = LocalDateTime.now(clock)
        val updated = ReciteArticlesTable.update({
            (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.isDeleted eq false)
        }) {
            it[ReciteArticlesTable.title] = title
            it[ReciteArticlesTable.content] = content
            it[ReciteArticlesTable.updatedAt] = now
        }
        if (updated <= 0) return@transaction null

        ReciteArticlesTable.selectAll()
            .where { ReciteArticlesTable.id eq articleId }
            .limit(1)
            .map(::toReciteArticleRow)
            .firstOrNull()
    }

    fun softDelete(articleId: Long): Boolean = transaction {
        val now = LocalDateTime.now(clock)
        ReciteArticlesTable.update({
            (ReciteArticlesTable.id eq articleId) and (ReciteArticlesTable.isDeleted eq false)
        }) {
            it[ReciteArticlesTable.isDeleted] = true
            it[ReciteArticlesTable.updatedAt] = now
        } > 0
    }

    private fun toReciteArticleRow(row: ResultRow): ReciteArticleRow = ReciteArticleRow(
        id = row[ReciteArticlesTable.id].value,
        userId = row[ReciteArticlesTable.userId],
        spaceId = row[ReciteArticlesTable.spaceId]?.value ?: error("recite_articles.space_id should not be null"),
        title = row[ReciteArticlesTable.title],
        content = row[ReciteArticlesTable.content],
        sourceLabel = row[ReciteArticlesTable.sourceLabel],
        isBuiltin = row[ReciteArticlesTable.isBuiltin],
        isDeleted = row[ReciteArticlesTable.isDeleted],
        createdAt = row[ReciteArticlesTable.createdAt],
        updatedAt = row[ReciteArticlesTable.updatedAt]
    )
}
