package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.UsersTable
import com.eduapp.backen.domain.exception.ResourceNotFoundException
import com.eduapp.backen.domain.model.UserAccountRow
import com.eduapp.backen.domain.repository.UserRepository
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.core.eq
import java.time.Clock
import java.time.LocalDateTime

/**
 * UserRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 用户表的 CRUD 操作（按 ID/用户名查找、创建、更新资料）
 * - 密码哈希更新、用户存在性校验
 * - 用户 ID 手动自增分配
 */
class UserRepositoryImpl(private val clock: Clock) : UserRepository {
    override fun findById(userId: Long): UserAccountRow? = transaction {
        UsersTable.selectAll().where { UsersTable.id eq userId }.limit(1).map(::toUserRow).firstOrNull()
    }

    override fun findByUsername(username: String): UserAccountRow? = transaction {
        UsersTable.selectAll().where { UsersTable.username eq username }
            .orderBy(UsersTable.updatedAt to SortOrder.DESC, UsersTable.id to SortOrder.DESC)
            .limit(1).map(::toUserRow).firstOrNull()
    }

    override fun createUser(username: String, passwordHash: String, displayName: String?, avatarKey: String, grade: String?): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        val newId = nextUserId()
        UsersTable.insert {
            it[id] = newId; it[UsersTable.username] = username; it[UsersTable.passwordHash] = passwordHash
            it[UsersTable.displayName] = displayName; it[UsersTable.avatarKey] = avatarKey; it[UsersTable.grade] = grade
            it[UsersTable.createdAt] = now; it[UsersTable.updatedAt] = now
        }
        UserAccountRow(newId, username, passwordHash, displayName, avatarKey, grade, now, now)
    }

    override fun touchUpdatedAt(userId: Long) {
        transaction {
            UsersTable.update({ UsersTable.id eq userId }) { it[updatedAt] = LocalDateTime.now(clock) }
        }
    }

    override fun updateProfile(userId: Long, username: String, displayName: String?, avatarKey: String, passwordHash: String?): UserAccountRow = transaction {
        val now = LocalDateTime.now(clock)
        UsersTable.update({ UsersTable.id eq userId }) {
            it[UsersTable.username] = username; it[UsersTable.displayName] = displayName; it[UsersTable.avatarKey] = avatarKey
            if (passwordHash != null) it[UsersTable.passwordHash] = passwordHash
            it[UsersTable.updatedAt] = now
        }
        UsersTable.selectAll().where { UsersTable.id eq userId }.limit(1).map(::toUserRow).first()
    }

    fun updatePasswordHash(userId: Long, passwordHash: String) = transaction {
        UsersTable.update({ UsersTable.id eq userId }) { it[UsersTable.passwordHash] = passwordHash; it[updatedAt] = LocalDateTime.now(clock) }
    }

    fun ensureUser(userId: Long) = transaction {
        if (UsersTable.selectAll().where { UsersTable.id eq userId }.limit(1).count() == 0L) {
            throw ResourceNotFoundException("用户不存在：用户编号=$userId")
        }
    }

    private fun nextUserId(): Long = (UsersTable.selectAll().orderBy(UsersTable.id to SortOrder.DESC).limit(1).firstOrNull()?.get(UsersTable.id) ?: 0L) + 1L

    private fun toUserRow(row: ResultRow) = UserAccountRow(row[UsersTable.id], row[UsersTable.username], row[UsersTable.passwordHash], row[UsersTable.displayName], row[UsersTable.avatarKey], row[UsersTable.grade], row[UsersTable.createdAt], row[UsersTable.updatedAt])
}
