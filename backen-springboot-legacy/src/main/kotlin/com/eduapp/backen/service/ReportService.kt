package com.eduapp.backen.service

import com.eduapp.backen.dto.response.DailyStatResponse
import com.eduapp.backen.dto.response.WeeklyReportResponse
import com.eduapp.backen.repository.ProblemRecordRepository
import com.eduapp.backen.repository.ReciteRecordRepository
import com.eduapp.backen.repository.StudyReportRepository
import com.eduapp.backen.repository.StudyReportRow
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** 周报服务，跨表聚合拍题记录与背诵记录，生成每日统计和每周总结。 */
@Service
class ReportService(
    private val problemRecordRepository: ProblemRecordRepository,
    private val reciteRecordRepository: ReciteRecordRepository,
    private val studyReportRepository: StudyReportRepository,
    private val learningSpaceService: LearningSpaceService,
    private val reportAggregator: ReportAggregator,
    private val clock: Clock
) {
    // 生成用户最近一周的学习周报。
    fun weekly(userId: Long): WeeklyReportResponse {
        val today = LocalDate.now(clock)
        val weekEnd = today
        val weekStart = today.minusDays(6)

        val from = LocalDateTime.of(weekStart, LocalTime.MIN)
        val to = LocalDateTime.of(weekEnd, LocalTime.MAX)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)

        val problemRows = problemRecordRepository.findByUserAndRange(userId, activeSpaceId, from, to)
        val reciteRows = reciteRecordRepository.findByUserAndRange(userId, activeSpaceId, from, to)

        val summary = reportAggregator.aggregate(weekStart, weekEnd, problemRows, reciteRows)

        studyReportRepository.upsert(
            StudyReportRow(
                userId = userId,
                reportDate = today,
                weekStart = weekStart,
                weekEnd = weekEnd,
                totalProblems = summary.totalProblems,
                correctProblems = summary.correctProblems,
                totalRecites = summary.totalRecites,
                avgReciteAccuracy = summary.avgReciteAccuracy
            )
        )

        return WeeklyReportResponse(
            weekStart = summary.weekStart,
            weekEnd = summary.weekEnd,
            totalProblems = summary.totalProblems,
            correctProblems = summary.correctProblems,
            totalRecites = summary.totalRecites,
            avgReciteAccuracy = summary.avgReciteAccuracy,
            dailyStats = summary.dailyStats.map {
                DailyStatResponse(
                    date = it.date,
                    problems = it.problems,
                    correctProblems = it.correctProblems,
                    recites = it.recites,
                    avgReciteAccuracy = it.avgReciteAccuracy
                )
            }
        )
    }
}

