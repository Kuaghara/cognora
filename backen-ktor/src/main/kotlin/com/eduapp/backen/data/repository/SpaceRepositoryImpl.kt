package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.domain.model.LearningSpaceRow
import org.jetbrains.exposed.v1.core.Op
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import org.jetbrains.exposed.v1.jdbc.update
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.neq
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * SpaceRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 学习空间的完整 CRUD（创建、更新、激活、软/硬删除）
 * - 按用户列出所有空间、查找活跃空间
 * - 激活/取消激活的互斥逻辑
 * - 重名校验、最近更新空间的自动激活
 */
class SpaceRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.SpaceRepository {
    override fun listByUser(userId: Long): List<LearningSpaceRow> = transaction {
        LearningSpacesTable.selectAll().where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }
            .orderBy(LearningSpacesTable.isActive to SortOrder.DESC, LearningSpacesTable.updatedAt to SortOrder.DESC, LearningSpacesTable.id to SortOrder.DESC).map(::toRow)
    }

    override fun findActiveByUser(userId: Long): LearningSpaceRow? = transaction {
        LearningSpacesTable.selectAll().where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) and (LearningSpacesTable.isActive eq true) }
            .orderBy(LearningSpacesTable.updatedAt to SortOrder.DESC).limit(1).map(::toRow).firstOrNull()
    }

    override fun findByIdAndUser(id: Long, userId: Long, includeDeleted: Boolean): LearningSpaceRow? = transaction {
        LearningSpacesTable.selectAll().where { (LearningSpacesTable.id eq id) and (LearningSpacesTable.userId eq userId) }.limit(1).map(::toRow).firstOrNull()?.takeIf { includeDeleted || !it.isDeleted }
    }

    override fun create(userId: Long, name: String, presetType: String, goal: String?, examDate: LocalDate?, activate: Boolean): LearningSpaceRow = transaction {
        val now = LocalDateTime.now(clock)
        if (activate) LearningSpacesTable.update({ (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }) { it[isActive] = false; it[updatedAt] = now }
        val id = (LearningSpacesTable.insert {
            it[LearningSpacesTable.userId] = userId; it[LearningSpacesTable.name] = name; it[LearningSpacesTable.presetType] = presetType; it[LearningSpacesTable.goal] = goal; it[LearningSpacesTable.examDate] = examDate; it[isActive] = activate; it[isDeleted] = false; it[createdAt] = now; it[updatedAt] = now
        } get LearningSpacesTable.id).value
        findByIdInternal(id) ?: error("learning_spaces row missing after create, id=$id")
    }

    override fun update(id: Long, userId: Long, name: String, goal: String?, examDate: LocalDate?): LearningSpaceRow? = transaction {
        val affected = LearningSpacesTable.update({ (LearningSpacesTable.id eq id) and (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }) { it[LearningSpacesTable.name] = name; it[LearningSpacesTable.goal] = goal; it[LearningSpacesTable.examDate] = examDate; it[updatedAt] = LocalDateTime.now(clock) }
        if (affected > 0) findByIdInternal(id) else null
    }

    override fun activate(id: Long, userId: Long): LearningSpaceRow? = transaction {
        val target = LearningSpacesTable.selectAll().where { (LearningSpacesTable.id eq id) and (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }.limit(1).firstOrNull() ?: return@transaction null
        val now = LocalDateTime.now(clock)
        LearningSpacesTable.update({ (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }) { it[isActive] = false; it[updatedAt] = now }
        LearningSpacesTable.update({ LearningSpacesTable.id eq target[LearningSpacesTable.id] }) { it[isActive] = true; it[updatedAt] = now }
        findByIdInternal(id)
    }

    override fun softDelete(id: Long, userId: Long): LearningSpaceRow? = transaction {
        val existing = LearningSpacesTable.selectAll().where { (LearningSpacesTable.id eq id) and (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }.limit(1).firstOrNull() ?: return@transaction null
        val now = LocalDateTime.now(clock)
        LearningSpacesTable.update({ LearningSpacesTable.id eq existing[LearningSpacesTable.id] }) { it[isDeleted] = true; it[isActive] = false; it[updatedAt] = now }
        toRow(existing).copy(isDeleted = true, isActive = false, updatedAt = now)
    }

    fun activateMostRecentlyUpdated(userId: Long): LearningSpaceRow? = transaction {
        val target = LearningSpacesTable.selectAll().where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }.orderBy(LearningSpacesTable.updatedAt to SortOrder.DESC, LearningSpacesTable.id to SortOrder.DESC).limit(1).firstOrNull() ?: return@transaction null
        activate(target[LearningSpacesTable.id].value, userId)
    }

    fun hasAnyUndeleted(userId: Long): Boolean = transaction { LearningSpacesTable.selectAll().where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.isDeleted eq false) }.limit(1).count() > 0 }
    override fun hardDeleteByUser(userId: Long): Int = transaction { LearningSpacesTable.deleteWhere { LearningSpacesTable.userId eq userId } }
    fun existsByName(userId: Long, name: String, excludeId: Long? = null): Boolean = transaction { LearningSpacesTable.selectAll().where { (LearningSpacesTable.userId eq userId) and (LearningSpacesTable.name eq name) and (LearningSpacesTable.isDeleted eq false) and (excludeId?.let { LearningSpacesTable.id neq it } ?: Op.TRUE) }.limit(1).count() > 0 }
    private fun findByIdInternal(id: Long): LearningSpaceRow? = LearningSpacesTable.selectAll().where { LearningSpacesTable.id eq id }.limit(1).map(::toRow).firstOrNull()
    private fun toRow(row: ResultRow) = LearningSpaceRow(row[LearningSpacesTable.id].value, row[LearningSpacesTable.userId], row[LearningSpacesTable.name], row[LearningSpacesTable.presetType], row[LearningSpacesTable.goal], row[LearningSpacesTable.examDate], row[LearningSpacesTable.isActive], row[LearningSpacesTable.isDeleted], row[LearningSpacesTable.createdAt], row[LearningSpacesTable.updatedAt])
}
