package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.AssistantPersonasTable
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class AssistantPersonaRepository(
    private val clock: Clock
) {
    fun findByUserAndSpace(userId: Long, spaceId: Long): AssistantPersonaRow? = transaction {
        AssistantPersonasTable.selectAll()
            .where {
                (AssistantPersonasTable.userId eq userId) and
                    (AssistantPersonasTable.spaceId eq spaceId)
            }
            .limit(1)
            .map(::toRow)
            .firstOrNull()
    }

    fun upsert(
        userId: Long,
        spaceId: Long,
        assistantName: String,
        assistantAvatarKey: String,
        tone: String,
        responseStyle: String,
        proactivePlan: Boolean
    ): AssistantPersonaRow = transaction {
        val now = LocalDateTime.now(clock)
        val existing = AssistantPersonasTable.selectAll()
            .where {
                (AssistantPersonasTable.userId eq userId) and
                    (AssistantPersonasTable.spaceId eq spaceId)
            }
            .limit(1)
            .firstOrNull()

        val id = if (existing == null) {
            (AssistantPersonasTable.insert {
                it[AssistantPersonasTable.userId] = userId
                it[AssistantPersonasTable.spaceId] = spaceId
                it[AssistantPersonasTable.assistantName] = assistantName
                it[AssistantPersonasTable.assistantAvatarKey] = assistantAvatarKey
                it[AssistantPersonasTable.tone] = tone
                it[AssistantPersonasTable.responseStyle] = responseStyle
                it[AssistantPersonasTable.proactivePlan] = proactivePlan
                it[AssistantPersonasTable.createdAt] = now
                it[AssistantPersonasTable.updatedAt] = now
            } get AssistantPersonasTable.id).value
        } else {
            val existingId = existing[AssistantPersonasTable.id].value
            AssistantPersonasTable.update({ AssistantPersonasTable.id eq existing[AssistantPersonasTable.id] }) {
                it[AssistantPersonasTable.assistantName] = assistantName
                it[AssistantPersonasTable.assistantAvatarKey] = assistantAvatarKey
                it[AssistantPersonasTable.tone] = tone
                it[AssistantPersonasTable.responseStyle] = responseStyle
                it[AssistantPersonasTable.proactivePlan] = proactivePlan
                it[AssistantPersonasTable.updatedAt] = now
            }
            existingId
        }

        AssistantPersonasTable.selectAll()
            .where { AssistantPersonasTable.id eq id }
            .limit(1)
            .map(::toRow)
            .first()
    }

    private fun toRow(row: ResultRow): AssistantPersonaRow {
        return AssistantPersonaRow(
            id = row[AssistantPersonasTable.id].value,
            userId = row[AssistantPersonasTable.userId],
            spaceId = row[AssistantPersonasTable.spaceId],
            assistantName = row[AssistantPersonasTable.assistantName],
            assistantAvatarKey = row[AssistantPersonasTable.assistantAvatarKey],
            tone = row[AssistantPersonasTable.tone],
            responseStyle = row[AssistantPersonasTable.responseStyle],
            proactivePlan = row[AssistantPersonasTable.proactivePlan],
            createdAt = row[AssistantPersonasTable.createdAt],
            updatedAt = row[AssistantPersonasTable.updatedAt]
        )
    }
}
