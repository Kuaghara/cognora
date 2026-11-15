package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.SpaceFeatureDataTable
import com.eduapp.backen.domain.model.SpaceFeatureDataRow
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
 * SpaceFeatureDataRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 空间小功能数据的查询（按用户+空间+功能码）
 * - 功能数据的 upsert（插入或更新 payload JSON）
 */
class SpaceFeatureDataRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.SpaceFeatureDataRepository {
    override fun find(userId: Long, spaceId: Long, featureCode: String): SpaceFeatureDataRow? = transaction {
        SpaceFeatureDataTable.selectAll().where { (SpaceFeatureDataTable.userId eq userId) and (SpaceFeatureDataTable.spaceId eq spaceId) and (SpaceFeatureDataTable.featureCode eq featureCode) }.limit(1).map(::toRow).firstOrNull()
    }

    override fun upsert(userId: Long, spaceId: Long, featureCode: String, payloadJson: String): SpaceFeatureDataRow = transaction {
        val now = LocalDateTime.now(clock)
        runCatching {
            SpaceFeatureDataTable.insert {
                it[SpaceFeatureDataTable.userId] = userId
                it[SpaceFeatureDataTable.spaceId] = spaceId
                it[SpaceFeatureDataTable.featureCode] = featureCode
                it[SpaceFeatureDataTable.payloadJson] = payloadJson
                it[SpaceFeatureDataTable.createdAt] = now
                it[SpaceFeatureDataTable.updatedAt] = now
            }
        }.onFailure {
            SpaceFeatureDataTable.update({ (SpaceFeatureDataTable.userId eq userId) and (SpaceFeatureDataTable.spaceId eq spaceId) and (SpaceFeatureDataTable.featureCode eq featureCode) }) {
                it[SpaceFeatureDataTable.payloadJson] = payloadJson
                it[SpaceFeatureDataTable.updatedAt] = now
            }
        }
        SpaceFeatureDataTable.selectAll().where { (SpaceFeatureDataTable.userId eq userId) and (SpaceFeatureDataTable.spaceId eq spaceId) and (SpaceFeatureDataTable.featureCode eq featureCode) }.limit(1).map(::toRow).first()
    }

    private fun toRow(row: ResultRow) = SpaceFeatureDataRow(
        id = row[SpaceFeatureDataTable.id].value,
        userId = row[SpaceFeatureDataTable.userId],
        spaceId = row[SpaceFeatureDataTable.spaceId],
        featureCode = row[SpaceFeatureDataTable.featureCode],
        payloadJson = row[SpaceFeatureDataTable.payloadJson],
        createdAt = row[SpaceFeatureDataTable.createdAt],
        updatedAt = row[SpaceFeatureDataTable.updatedAt]
    )
}
