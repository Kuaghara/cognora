package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.StudyReportsTable
import com.eduapp.backen.domain.model.StudyReportRow
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDate

class StudyReportRepositoryImpl : com.eduapp.backen.domain.repository.StudyReportRepository {
    override fun findByUser(userId: Long): List<StudyReportRow> = transaction {
        StudyReportsTable.selectAll().where { StudyReportsTable.userId eq userId }
            .orderBy(StudyReportsTable.reportDate to SortOrder.DESC).limit(1).map {
                StudyReportRow(it[StudyReportsTable.userId], it[StudyReportsTable.reportDate], it[StudyReportsTable.weekStart], it[StudyReportsTable.weekEnd], it[StudyReportsTable.totalProblems], it[StudyReportsTable.correctProblems], it[StudyReportsTable.totalRecites], it[StudyReportsTable.avgReciteAccuracy])
            }
    }
}
