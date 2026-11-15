package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.SpaceWorkspaceConfigsTable
import com.eduapp.backen.domain.model.SpaceWorkspaceConfigRow
import com.eduapp.backen.util.JsonListCodec
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.core.eq
import java.time.Clock
import java.time.LocalDateTime

/**
 * SpaceWorkspaceConfigRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 空间工作区配置的查询（按用户+空间）
 * - 副功能列表的 upsert（插入或更新）
 * - JSON 编解码副功能列表
 */
class SpaceWorkspaceConfigRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.SpaceWorkspaceConfigRepository {
    override fun findByUserAndSpace(userId: Long, spaceId: Long): SpaceWorkspaceConfigRow? = transaction {
        SpaceWorkspaceConfigsTable.selectAll().where { (SpaceWorkspaceConfigsTable.userId eq userId) and (SpaceWorkspaceConfigsTable.spaceId eq spaceId) }.limit(1).map(::toRow).firstOrNull()
    }

    override fun upsert(userId: Long, spaceId: Long, secondaryFeatures: List<String>): SpaceWorkspaceConfigRow = transaction {
        val now = LocalDateTime.now(clock)
        val encoded = JsonListCodec.encode(secondaryFeatures)
        runCatching {
            SpaceWorkspaceConfigsTable.insert {
                it[SpaceWorkspaceConfigsTable.userId] = userId
                it[SpaceWorkspaceConfigsTable.spaceId] = spaceId
                it[SpaceWorkspaceConfigsTable.secondaryFeaturesJson] = encoded
                it[SpaceWorkspaceConfigsTable.createdAt] = now
                it[SpaceWorkspaceConfigsTable.updatedAt] = now
            }
        }.onFailure {
            SpaceWorkspaceConfigsTable.update({ (SpaceWorkspaceConfigsTable.userId eq userId) and (SpaceWorkspaceConfigsTable.spaceId eq spaceId) }) {
                it[SpaceWorkspaceConfigsTable.secondaryFeaturesJson] = encoded
                it[SpaceWorkspaceConfigsTable.updatedAt] = now
            }
        }
        SpaceWorkspaceConfigsTable.selectAll().where { (SpaceWorkspaceConfigsTable.userId eq userId) and (SpaceWorkspaceConfigsTable.spaceId eq spaceId) }.limit(1).map(::toRow).first()
    }

    private fun toRow(row: ResultRow) = SpaceWorkspaceConfigRow(
        id = row[SpaceWorkspaceConfigsTable.id].value,
        userId = row[SpaceWorkspaceConfigsTable.userId],
        spaceId = row[SpaceWorkspaceConfigsTable.spaceId],
        secondaryFeatures = JsonListCodec.decode(row[SpaceWorkspaceConfigsTable.secondaryFeaturesJson]),
        createdAt = row[SpaceWorkspaceConfigsTable.createdAt],
        updatedAt = row[SpaceWorkspaceConfigsTable.updatedAt]
    )
}
