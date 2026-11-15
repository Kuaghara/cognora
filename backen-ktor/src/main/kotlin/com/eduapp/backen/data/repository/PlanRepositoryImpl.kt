package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.StudyPlansTable
import com.eduapp.backen.data.database.LearningSpacesTable
import com.eduapp.backen.domain.model.StudyPlanRow
import org.jetbrains.exposed.v1.core.dao.id.EntityID
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * PlanRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 学习计划的创建、查询（按用户+周次）、部分更新、删除
 * - 将 LocalDate 字符串解析及计划状态管理
 */
class PlanRepositoryImpl(private val clock: Clock) : com.eduapp.backen.domain.repository.PlanRepository {
    override fun create(spaceId: Long, userId: Long, planType: String, title: String, startDate: String, endDate: String, isLongTerm: Boolean): StudyPlanRow = transaction {
        val now = LocalDateTime.now(clock)
        val id = StudyPlansTable.insert {
            it[StudyPlansTable.userId] = userId
            it[StudyPlansTable.spaceId] = EntityID(spaceId, LearningSpacesTable)
            it[StudyPlansTable.planType] = planType
            it[StudyPlansTable.title] = title
            it[StudyPlansTable.startDate] = LocalDate.parse(startDate)
            it[StudyPlansTable.endDate] = LocalDate.parse(endDate)
            it[StudyPlansTable.isLongTerm] = isLongTerm
            it[StudyPlansTable.status] = "ACTIVE"
            it[StudyPlansTable.planSource] = "USER"
            it[StudyPlansTable.createdAt] = now
            it[StudyPlansTable.updatedAt] = now
        } get StudyPlansTable.id
        findByIdInternal(id.value) ?: error("plan missing after insert: $id")
    }

    override fun findByUserAndWeek(userId: Long, weekStart: String): List<StudyPlanRow> = transaction {
        val start = LocalDate.parse(weekStart); val end = start.plusDays(6)
        StudyPlansTable.selectAll().where {
            (StudyPlansTable.userId eq userId) and (StudyPlansTable.startDate lessEq end) and (StudyPlansTable.endDate greaterEq start)
        }.orderBy(StudyPlansTable.isLongTerm to SortOrder.ASC, StudyPlansTable.createdAt to SortOrder.DESC, StudyPlansTable.id to SortOrder.DESC).map(::toRow)
    }

    override fun patch(planId: Long, userId: Long, planType: String?, title: String?, startDate: String?, endDate: String?, isLongTerm: Boolean?, status: String?): StudyPlanRow? = transaction {
        val now = LocalDateTime.now(clock)
        val affected = StudyPlansTable.update({ (StudyPlansTable.id eq planId) and (StudyPlansTable.userId eq userId) }) { stmt ->
            planType?.let { stmt[StudyPlansTable.planType] = it }; title?.let { stmt[StudyPlansTable.title] = it }
            startDate?.let { stmt[StudyPlansTable.startDate] = LocalDate.parse(it) }; endDate?.let { stmt[StudyPlansTable.endDate] = LocalDate.parse(it) }
            isLongTerm?.let { stmt[StudyPlansTable.isLongTerm] = it }; status?.let { stmt[StudyPlansTable.status] = it }
            stmt[StudyPlansTable.updatedAt] = now
        }
        if (affected <= 0) null else findByIdInternal(planId)
    }

    override fun deleteByIdAndUser(planId: Long, userId: Long): Boolean = transaction { StudyPlansTable.deleteWhere { (StudyPlansTable.id eq planId) and (StudyPlansTable.userId eq userId) } > 0 }

    private fun findByIdInternal(id: Long): StudyPlanRow? = StudyPlansTable.selectAll().where { StudyPlansTable.id eq id }.limit(1).map(::toRow).firstOrNull()

    private fun toRow(row: ResultRow) = StudyPlanRow(row[StudyPlansTable.id].value, row[StudyPlansTable.userId], row[StudyPlansTable.spaceId]?.value ?: 0L, row[StudyPlansTable.planType], row[StudyPlansTable.title], row[StudyPlansTable.startDate], row[StudyPlansTable.endDate], row[StudyPlansTable.isLongTerm], row[StudyPlansTable.status], row[StudyPlansTable.planSource], row[StudyPlansTable.createdAt], row[StudyPlansTable.updatedAt])
}
