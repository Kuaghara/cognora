package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.StudyPlansTable
import com.eduapp.backen.repository.tables.LearningSpacesTable
import org.jetbrains.exposed.dao.id.EntityID
import org.jetbrains.exposed.sql.ResultRow
import org.jetbrains.exposed.sql.SortOrder
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.greaterEq
import org.jetbrains.exposed.sql.SqlExpressionBuilder.less
import org.jetbrains.exposed.sql.SqlExpressionBuilder.lessEq
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.deleteWhere
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.selectAll
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime

@Repository
class PlanRepository(private val clock: Clock) {
    fun insert(
        userId: Long,
        spaceId: Long,
        planType: String,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean,
        status: String,
        source: String
    ): StudyPlanRow = transaction {
        val now = LocalDateTime.now(clock)
        val id = (StudyPlansTable.insert {
            it[StudyPlansTable.userId] = userId
            it[StudyPlansTable.spaceId] = EntityID(spaceId, LearningSpacesTable)
            it[StudyPlansTable.planType] = planType
            it[StudyPlansTable.title] = title
            it[StudyPlansTable.startDate] = startDate
            it[StudyPlansTable.endDate] = endDate
            it[StudyPlansTable.isLongTerm] = isLongTerm
            it[StudyPlansTable.status] = status
            it[StudyPlansTable.planSource] = source
            it[StudyPlansTable.createdAt] = now
            it[StudyPlansTable.updatedAt] = now
        } get StudyPlansTable.id).value
        findByIdInternal(id)
            ?: error("study_plans row missing after insert: id=$id")
    }

    fun findById(id: Long): StudyPlanRow? = transaction { findByIdInternal(id) }

    fun findByIdAndUser(id: Long, userId: Long, spaceId: Long): StudyPlanRow? = transaction {
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.id eq id) and
                    (StudyPlansTable.userId eq userId) and
                    (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable))
            }
            .limit(1)
            .map(::toStudyPlanRow)
            .firstOrNull()
    }

    fun findByDay(userId: Long, spaceId: Long, date: LocalDate): List<StudyPlanRow> = transaction {
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.userId eq userId) and
                        (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
                        (StudyPlansTable.startDate lessEq date) and
                        (StudyPlansTable.endDate greaterEq date)
            }
            .orderBy(
                StudyPlansTable.isLongTerm to SortOrder.ASC,
                StudyPlansTable.createdAt to SortOrder.DESC,
                StudyPlansTable.id to SortOrder.DESC
            )
            .map(::toStudyPlanRow)
    }

    fun findByWeekOverlap(userId: Long, spaceId: Long, weekStart: LocalDate, weekEnd: LocalDate): List<StudyPlanRow> = transaction {
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.userId eq userId) and
                        (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
                        (StudyPlansTable.startDate lessEq weekEnd) and
                        (StudyPlansTable.endDate greaterEq weekStart)
            }
            .orderBy(
                StudyPlansTable.isLongTerm to SortOrder.ASC,
                StudyPlansTable.createdAt to SortOrder.DESC,
                StudyPlansTable.id to SortOrder.DESC
            )
            .map(::toStudyPlanRow)
    }

    fun updateByIdAndUser(
        id: Long,
        userId: Long,
        spaceId: Long,
        planType: String,
        title: String,
        startDate: LocalDate,
        endDate: LocalDate,
        isLongTerm: Boolean,
        status: String
    ): StudyPlanRow? = transaction {
        val now = LocalDateTime.now(clock)
        val affected = StudyPlansTable.update({
            (StudyPlansTable.id eq id) and
                (StudyPlansTable.userId eq userId) and
                (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable))
        }) {
            it[StudyPlansTable.planType] = planType
            it[StudyPlansTable.title] = title
            it[StudyPlansTable.startDate] = startDate
            it[StudyPlansTable.endDate] = endDate
            it[StudyPlansTable.isLongTerm] = isLongTerm
            it[StudyPlansTable.status] = status
            it[StudyPlansTable.updatedAt] = now
        }
        if (affected <= 0) return@transaction null
        findByIdInternal(id)
    }

    fun deleteByIdAndUser(id: Long, userId: Long, spaceId: Long): Boolean = transaction {
        StudyPlansTable.deleteWhere {
            (StudyPlansTable.id eq id) and
                (StudyPlansTable.userId eq userId) and
                (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable))
        } > 0
    }

    fun countTodayTask(userId: Long, spaceId: Long, date: LocalDate): Int = transaction {
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.userId eq userId) and
                        (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
                        (StudyPlansTable.startDate lessEq date) and
                        (StudyPlansTable.endDate greaterEq date)
            }
            .count()
            .toInt()
    }

    fun countActiveLongTerm(userId: Long, spaceId: Long, date: LocalDate): Int = transaction {
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.userId eq userId) and
                        (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
                        (StudyPlansTable.isLongTerm eq true) and
                        (StudyPlansTable.startDate lessEq date) and
                        (StudyPlansTable.endDate greaterEq date)
            }
            .count()
            .toInt()
    }

    fun countWeekPlanned(userId: Long, spaceId: Long, weekStart: LocalDate, weekEnd: LocalDate): Int = transaction {
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.userId eq userId) and
                        (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
                        (StudyPlansTable.startDate lessEq weekEnd) and
                        (StudyPlansTable.endDate greaterEq weekStart)
            }
            .count()
            .toInt()
    }

    fun countCreatedOnDate(userId: Long, spaceId: Long, date: LocalDate): Int = transaction {
        val start = date.atStartOfDay()
        val end = date.plusDays(1).atStartOfDay()
        StudyPlansTable.selectAll()
            .where {
                (StudyPlansTable.userId eq userId) and
                        (StudyPlansTable.spaceId eq EntityID(spaceId, LearningSpacesTable)) and
                        (StudyPlansTable.createdAt greaterEq start) and
                        (StudyPlansTable.createdAt less end)
            }
            .count()
            .toInt()
    }

    private fun findByIdInternal(id: Long): StudyPlanRow? {
        return StudyPlansTable.selectAll()
            .where { StudyPlansTable.id eq id }
            .limit(1)
            .map(::toStudyPlanRow)
            .firstOrNull()
    }

    private fun toStudyPlanRow(row: ResultRow): StudyPlanRow = StudyPlanRow(
        id = row[StudyPlansTable.id].value,
        userId = row[StudyPlansTable.userId],
        spaceId = row[StudyPlansTable.spaceId]?.value ?: 0L,
        planType = row[StudyPlansTable.planType],
        title = row[StudyPlansTable.title],
        startDate = row[StudyPlansTable.startDate],
        endDate = row[StudyPlansTable.endDate],
        isLongTerm = row[StudyPlansTable.isLongTerm],
        status = row[StudyPlansTable.status],
        source = row[StudyPlansTable.planSource],
        createdAt = row[StudyPlansTable.createdAt],
        updatedAt = row[StudyPlansTable.updatedAt]
    )
}
