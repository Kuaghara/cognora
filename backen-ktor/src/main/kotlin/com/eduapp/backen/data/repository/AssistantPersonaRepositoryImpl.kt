package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.AssistantPersonasTable
import com.eduapp.backen.domain.model.AssistantPersonaRow
import com.eduapp.backen.domain.repository.AssistantPersonaRepository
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
 * AssistantPersonaRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 助学团助教人设查询（按用户+空间）
 * - 默认人设的获取或创建
 * - 人设信息的更新（upsert）
 */
class AssistantPersonaRepositoryImpl(private val clock: Clock) : AssistantPersonaRepository {

    companion object {
        const val DEFAULT_NAME = "学习教练"
        const val DEFAULT_AVATAR = "coach"
        const val DEFAULT_BIO = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }

    override fun findByUserAndSpace(userId: Long, spaceId: Long): AssistantPersonaRow? = transaction {
        queryByUserAndSpace(userId, spaceId)
    }

    override fun getOrCreateDefault(userId: Long, spaceId: Long): AssistantPersonaRow = transaction {
        queryByUserAndSpace(userId, spaceId) ?: run {
            val now = LocalDateTime.now(clock)
            runCatching {
                AssistantPersonasTable.insert {
                    it[AssistantPersonasTable.userId] = userId
                    it[AssistantPersonasTable.spaceId] = spaceId
                    it[assistantName] = DEFAULT_NAME
                    it[assistantAvatarKey] = DEFAULT_AVATAR
                    it[assistantBio] = DEFAULT_BIO
                    it[tone] = "鼓励型"
                    it[responseStyle] = "步骤清晰"
                    it[proactivePlan] = true
                    it[createdAt] = now
                    it[updatedAt] = now
                }
            }
            queryByUserAndSpace(userId, spaceId)
                ?: error("assistant_personas row missing after insert, userId=$userId, spaceId=$spaceId")
        }
    }

    override fun upsert(
        userId: Long,
        spaceId: Long,
        assistantName: String,
        assistantAvatarKey: String,
        assistantBio: String
    ): AssistantPersonaRow = transaction {
        val now = LocalDateTime.now(clock)
        if (queryByUserAndSpace(userId, spaceId) != null) {
            AssistantPersonasTable.update({ (AssistantPersonasTable.userId eq userId) and (AssistantPersonasTable.spaceId eq spaceId) }) {
                it[AssistantPersonasTable.assistantName] = assistantName
                it[AssistantPersonasTable.assistantAvatarKey] = assistantAvatarKey
                it[AssistantPersonasTable.assistantBio] = assistantBio
                it[updatedAt] = now
            }
        } else {
            runCatching {
                AssistantPersonasTable.insert {
                    it[AssistantPersonasTable.userId] = userId
                    it[AssistantPersonasTable.spaceId] = spaceId
                    it[AssistantPersonasTable.assistantName] = assistantName
                    it[AssistantPersonasTable.assistantAvatarKey] = assistantAvatarKey
                    it[AssistantPersonasTable.assistantBio] = assistantBio
                    it[tone] = "鼓励型"
                    it[responseStyle] = "步骤清晰"
                    it[proactivePlan] = true
                    it[createdAt] = now
                    it[updatedAt] = now
                }
            }
        }
        queryByUserAndSpace(userId, spaceId)
            ?: error("assistant_personas row missing after upsert, userId=$userId, spaceId=$spaceId")
    }

    private fun queryByUserAndSpace(userId: Long, spaceId: Long): AssistantPersonaRow? =
        AssistantPersonasTable.selectAll()
            .where { (AssistantPersonasTable.userId eq userId) and (AssistantPersonasTable.spaceId eq spaceId) }
            .limit(1).map(::toRow).firstOrNull()

    private fun toRow(row: ResultRow) = AssistantPersonaRow(
        id = row[AssistantPersonasTable.id].value,
        userId = row[AssistantPersonasTable.userId],
        spaceId = row[AssistantPersonasTable.spaceId],
        assistantName = row[AssistantPersonasTable.assistantName],
        assistantAvatarKey = row[AssistantPersonasTable.assistantAvatarKey],
        assistantBio = row[AssistantPersonasTable.assistantBio],
        createdAt = row[AssistantPersonasTable.createdAt],
        updatedAt = row[AssistantPersonasTable.updatedAt]
    )
}
