package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.data.database.SpaceCuratedContentTable
import com.eduapp.backen.domain.model.SpaceCuratedContentRow
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq

/**
 * SpaceCuratedContentRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 空间精选资料的查询（按空间获取已启用的内容）
 * - 按排序字段排序，支持分类筛选
 */
class SpaceCuratedContentRepositoryImpl : com.eduapp.backen.domain.repository.SpaceCuratedContentRepository {
    override fun findEnabledBySpace(spaceId: Long): List<SpaceCuratedContentRow> = transaction {
        SpaceCuratedContentTable.selectAll().where { (SpaceCuratedContentTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and (SpaceCuratedContentTable.isEnabled eq true) }
            .orderBy(SpaceCuratedContentTable.sortOrder to SortOrder.ASC, SpaceCuratedContentTable.updatedAt to SortOrder.DESC).map(::toRow)
    }

    private fun toRow(row: ResultRow) = SpaceCuratedContentRow(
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
