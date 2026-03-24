package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.SpaceFeatureDataTable
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class SpaceFeatureDataRepository(
    private val clock: Clock
) {
    fun findByUserSpaceAndCode(
        userId: Long,
        spaceId: Long,
        featureCode: String
    ): SpaceFeatureDataRow? = transaction {
        SpaceFeatureDataTable.selectAll()
            .where {
                (SpaceFeatureDataTable.userId eq userId) and
                    (SpaceFeatureDataTable.spaceId eq spaceId) and
                    (SpaceFeatureDataTable.featureCode eq featureCode)
            }
            .limit(1)
            .map(::toRow)
            .firstOrNull()
    }

    fun upsert(
        userId: Long,
        spaceId: Long,
        featureCode: String,
        payloadJson: String
    ): SpaceFeatureDataRow = transaction {
        val now = LocalDateTime.now(clock)
        val existing = SpaceFeatureDataTable.selectAll()
            .where {
                (SpaceFeatureDataTable.userId eq userId) and
                    (SpaceFeatureDataTable.spaceId eq spaceId) and
                    (SpaceFeatureDataTable.featureCode eq featureCode)
            }
            .limit(1)
            .firstOrNull()

        val id = if (existing == null) {
            (SpaceFeatureDataTable.insert {
                it[SpaceFeatureDataTable.userId] = userId
                it[SpaceFeatureDataTable.spaceId] = spaceId
                it[SpaceFeatureDataTable.featureCode] = featureCode
                it[SpaceFeatureDataTable.payloadJson] = payloadJson
                it[SpaceFeatureDataTable.createdAt] = now
                it[SpaceFeatureDataTable.updatedAt] = now
            } get SpaceFeatureDataTable.id).value
        } else {
            val existingId = existing[SpaceFeatureDataTable.id].value
            SpaceFeatureDataTable.update({ SpaceFeatureDataTable.id eq existing[SpaceFeatureDataTable.id] }) {
                it[SpaceFeatureDataTable.payloadJson] = payloadJson
                it[SpaceFeatureDataTable.updatedAt] = now
            }
            existingId
        }

        SpaceFeatureDataTable.selectAll()
            .where { SpaceFeatureDataTable.id eq id }
            .limit(1)
            .map(::toRow)
            .first()
    }

    private fun toRow(row: ResultRow): SpaceFeatureDataRow {
        return SpaceFeatureDataRow(
            id = row[SpaceFeatureDataTable.id].value,
            userId = row[SpaceFeatureDataTable.userId],
            spaceId = row[SpaceFeatureDataTable.spaceId],
            featureCode = row[SpaceFeatureDataTable.featureCode],
            payloadJson = row[SpaceFeatureDataTable.payloadJson],
            createdAt = row[SpaceFeatureDataTable.createdAt],
            updatedAt = row[SpaceFeatureDataTable.updatedAt]
        )
    }
}
