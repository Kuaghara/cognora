package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.AssistantMessagesTable
import com.eduapp.backen.domain.model.AssistantMessageRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.core.eq
import java.time.Clock
import java.time.LocalDateTime

/**
 * AssistantHistoryRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 助学团对话历史存储与查询
 * - 用户/助手对话轮次的保存
 * - 历史消息数量溢出裁剪
 */
class AssistantHistoryRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.AssistantHistoryRepository {
    override fun findRecentByUser(userId: Long, limit: Int): List<AssistantMessageRow> = transaction {
        AssistantMessagesTable.selectAll().where { AssistantMessagesTable.userId eq userId }.orderBy(AssistantMessagesTable.createdAt to SortOrder.DESC, AssistantMessagesTable.id to SortOrder.DESC).limit(limit).map { AssistantMessageRow(it[AssistantMessagesTable.id].value, it[AssistantMessagesTable.userId], it[AssistantMessagesTable.role], it[AssistantMessagesTable.content], it[AssistantMessagesTable.createdAt]) }.reversed()
    }
    override fun saveTurn(userId: Long, userMessage: String, assistantMessage: String, maxMessages: Int) = transaction {
        val now = LocalDateTime.now(clock)
        AssistantMessagesTable.insert { it[AssistantMessagesTable.userId] = userId; it[role] = "user"; it[content] = userMessage.take(800); it[createdAt] = now }
        AssistantMessagesTable.insert { it[AssistantMessagesTable.userId] = userId; it[role] = "assistant"; it[content] = assistantMessage.take(1500); it[createdAt] = now }
        trimOverflow(userId, maxMessages)
    }
    private fun trimOverflow(userId: Long, maxMessages: Int) {
        val overflow = (AssistantMessagesTable.selectAll().where { AssistantMessagesTable.userId eq userId }.count() - maxMessages).toInt()
        if (overflow <= 0) return
        AssistantMessagesTable.selectAll().where { AssistantMessagesTable.userId eq userId }.orderBy(AssistantMessagesTable.createdAt to SortOrder.ASC, AssistantMessagesTable.id to SortOrder.ASC).limit(overflow).map { it[AssistantMessagesTable.id].value }.forEach { id -> AssistantMessagesTable.deleteWhere { AssistantMessagesTable.id eq id } }
    }
}
