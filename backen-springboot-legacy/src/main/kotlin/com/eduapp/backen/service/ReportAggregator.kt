package com.eduapp.backen.service

import com.eduapp.backen.domain.model.DailyStat
import com.eduapp.backen.domain.model.WeeklySummary
import com.eduapp.backen.repository.ProblemRecordRow
import com.eduapp.backen.repository.ReciteRecordRow
import org.springframework.stereotype.Component
import java.time.LocalDate

/** 周报聚合器，按日期分组统计每日做题数、正确数、背诵次数和平均准确率。 */
@Component
class ReportAggregator {
    // 按日期分组聚合拍题与背诵数据，生成每日统计和每周汇总。
    fun aggregate(
        weekStart: LocalDate,
        weekEnd: LocalDate,
        problems: List<ProblemRecordRow>,
        recites: List<ReciteRecordRow>
    ): WeeklySummary {
        val totalProblems = problems.size
        val correctProblems = problems.count { it.isCorrect }
        val totalRecites = recites.size
        val avgReciteAccuracy = if (recites.isEmpty()) 0.0 else recites.map { it.accuracy }.average()

        val problemByDate = problems.groupBy { it.createdAt.toLocalDate() }
        val reciteByDate = recites.groupBy { it.createdAt.toLocalDate() }

        val daily = generateSequence(weekStart) { d ->
            if (d < weekEnd) d.plusDays(1) else null
        }.map { date ->
            val problemRecords = problemByDate[date].orEmpty()
            val reciteRecords = reciteByDate[date].orEmpty()
            DailyStat(
                date = date.toString(),
                problems = problemRecords.size,
                correctProblems = problemRecords.count { it.isCorrect },
                recites = reciteRecords.size,
                avgReciteAccuracy = if (reciteRecords.isEmpty()) 0.0 else reciteRecords.map { it.accuracy }.average()
            )
        }.toList()

        return WeeklySummary(
            weekStart = weekStart.toString(),
            weekEnd = weekEnd.toString(),
            totalProblems = totalProblems,
            correctProblems = correctProblems,
            totalRecites = totalRecites,
            avgReciteAccuracy = avgReciteAccuracy,
            dailyStats = daily
        )
    }
}

