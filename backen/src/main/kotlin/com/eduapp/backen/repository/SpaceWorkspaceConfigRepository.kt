package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.SpaceWorkspaceConfigsTable
import com.eduapp.backen.util.JsonListCodec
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
class SpaceWorkspaceConfigRepository(
    private val clock: Clock
) {
    fun findByUserAndSpace(userId: Long, spaceId: Long): SpaceWorkspaceConfigRow? = transaction {
        SpaceWorkspaceConfigsTable.selectAll()
            .where {
                (SpaceWorkspaceConfigsTable.userId eq userId) and
                    (SpaceWorkspaceConfigsTable.spaceId eq spaceId)
            }
            .limit(1)
            .map(::toRow)
            .firstOrNull()
    }

    fun upsert(
        userId: Long,
        spaceId: Long,
        secondaryFeatures: List<String>
    ): SpaceWorkspaceConfigRow = transaction {
        val now = LocalDateTime.now(clock)
        val json = JsonListCodec.encode(secondaryFeatures)

        val existing = SpaceWorkspaceConfigsTable.selectAll()
            .where {
                (SpaceWorkspaceConfigsTable.userId eq userId) and
                    (SpaceWorkspaceConfigsTable.spaceId eq spaceId)
            }
            .limit(1)
            .firstOrNull()

        val id = if (existing == null) {
            (SpaceWorkspaceConfigsTable.insert {
                it[SpaceWorkspaceConfigsTable.userId] = userId
                it[SpaceWorkspaceConfigsTable.spaceId] = spaceId
                it[SpaceWorkspaceConfigsTable.secondaryFeaturesJson] = json
                it[SpaceWorkspaceConfigsTable.createdAt] = now
                it[SpaceWorkspaceConfigsTable.updatedAt] = now
            } get SpaceWorkspaceConfigsTable.id).value
        } else {
            val existingId = existing[SpaceWorkspaceConfigsTable.id].value
            SpaceWorkspaceConfigsTable.update({ SpaceWorkspaceConfigsTable.id eq existing[SpaceWorkspaceConfigsTable.id] }) {
                it[SpaceWorkspaceConfigsTable.secondaryFeaturesJson] = json
                it[SpaceWorkspaceConfigsTable.updatedAt] = now
            }
            existingId
        }

        SpaceWorkspaceConfigsTable.selectAll()
            .where { SpaceWorkspaceConfigsTable.id eq id }
            .limit(1)
            .map(::toRow)
            .first()
    }

    private fun toRow(row: ResultRow): SpaceWorkspaceConfigRow {
        return SpaceWorkspaceConfigRow(
            id = row[SpaceWorkspaceConfigsTable.id].value,
            userId = row[SpaceWorkspaceConfigsTable.userId],
            spaceId = row[SpaceWorkspaceConfigsTable.spaceId],
            secondaryFeatures = JsonListCodec.decode(row[SpaceWorkspaceConfigsTable.secondaryFeaturesJson]),
            createdAt = row[SpaceWorkspaceConfigsTable.createdAt],
            updatedAt = row[SpaceWorkspaceConfigsTable.updatedAt]
        )
    }
}
