package com.eduapp.backen.data.repository

import com.eduapp.backen.data.database.StudyReportsTable
import com.eduapp.backen.domain.model.StudyReportRow
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.LocalDate

/**
 * StudyReportRepository 的 Exposed 数据层实现。
 *
 * ## 职责
 * - 学习报告查询（按用户获取最新报告）
 * - 返回每日/每周的学习统计数据
 */
class StudyReportRepositoryImpl : com.eduapp.backen.domain.repository.StudyReportRepository {
    override fun findByUser(userId: Long): List<StudyReportRow> = transaction {
        StudyReportsTable.selectAll().where { StudyReportsTable.userId eq userId }
            .orderBy(StudyReportsTable.reportDate to SortOrder.DESC).limit(1).map {
                StudyReportRow(it[StudyReportsTable.userId], it[StudyReportsTable.reportDate], it[StudyReportsTable.weekStart], it[StudyReportsTable.weekEnd], it[StudyReportsTable.totalProblems], it[StudyReportsTable.correctProblems], it[StudyReportsTable.totalRecites], it[StudyReportsTable.avgReciteAccuracy])
            }
    }
}
