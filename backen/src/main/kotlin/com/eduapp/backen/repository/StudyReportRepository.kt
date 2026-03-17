package com.eduapp.backen.repository

import com.eduapp.backen.repository.tables.StudyReportsTable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import org.springframework.stereotype.Repository
import java.time.Clock
import java.time.LocalDateTime

@Repository
class StudyReportRepository(private val clock: Clock) {
    fun upsert(report: StudyReportRow) {
        transaction {
            val now = LocalDateTime.now(clock)
            val existing = StudyReportsTable.selectAll().where {
                (StudyReportsTable.userId eq report.userId) and (StudyReportsTable.reportDate eq report.reportDate)
            }.singleOrNull()

            if (existing == null) {
                StudyReportsTable.insert {
                    it[userId] = report.userId
                    it[StudyReportsTable.reportDate] = report.reportDate
                    it[StudyReportsTable.weekStart] = report.weekStart
                    it[StudyReportsTable.weekEnd] = report.weekEnd
                    it[StudyReportsTable.totalProblems] = report.totalProblems
                    it[StudyReportsTable.correctProblems] = report.correctProblems
                    it[StudyReportsTable.totalRecites] = report.totalRecites
                    it[StudyReportsTable.avgReciteAccuracy] = report.avgReciteAccuracy
                    it[StudyReportsTable.createdAt] = now
                    it[StudyReportsTable.updatedAt] = now
                }
            } else {
                StudyReportsTable.update({ StudyReportsTable.id eq existing[StudyReportsTable.id] }) {
                    it[StudyReportsTable.weekStart] = report.weekStart
                    it[StudyReportsTable.weekEnd] = report.weekEnd
                    it[StudyReportsTable.totalProblems] = report.totalProblems
                    it[StudyReportsTable.correctProblems] = report.correctProblems
                    it[StudyReportsTable.totalRecites] = report.totalRecites
                    it[StudyReportsTable.avgReciteAccuracy] = report.avgReciteAccuracy
                    it[StudyReportsTable.updatedAt] = now
                }
            }
        }
    }
}
