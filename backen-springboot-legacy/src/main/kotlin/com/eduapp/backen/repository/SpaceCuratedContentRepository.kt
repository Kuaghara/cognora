package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.SpaceCuratedContentTable
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository

@Repository
class SpaceCuratedContentRepository {
    fun findEnabledBySpace(spaceId: Long): List<SpaceCuratedContentRow> = transaction {
        SpaceCuratedContentTable.selectAll()
            .where {
                (SpaceCuratedContentTable.spaceId eq spaceId) and
                    (SpaceCuratedContentTable.isEnabled eq true)
            }
            .orderBy(
                SpaceCuratedContentTable.sortOrder to SortOrder.ASC,
                SpaceCuratedContentTable.updatedAt to SortOrder.DESC,
                SpaceCuratedContentTable.id to SortOrder.DESC
            )
            .map(::toRow)
    }

    private fun toRow(row: ResultRow): SpaceCuratedContentRow {
        return SpaceCuratedContentRow(
            id = row[SpaceCuratedContentTable.id].value,
            spaceId = row[SpaceCuratedContentTable.spaceId].value,
            category = row[SpaceCuratedContentTable.category],
            title = row[SpaceCuratedContentTable.title],
            summary = row[SpaceCuratedContentTable.summary],
            content = row[SpaceCuratedContentTable.content],
            tags = JsonListCodec.decode(row[SpaceCuratedContentTable.tagsJson]),
            sortOrder = row[SpaceCuratedContentTable.sortOrder],
            isEnabled = row[SpaceCuratedContentTable.isEnabled],
            updatedAt = row[SpaceCuratedContentTable.updatedAt]
        )
    }
}

