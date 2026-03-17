package com.eduapp.backen.service

import com.eduapp.backen.repository.ProblemRecordRow
import com.eduapp.backen.repository.ReciteRecordRow
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReportAggregatorTest {
    private val aggregator = ReportAggregator()

    @Test
    fun `should aggregate weekly stats and fill seven days`() {
        val weekStart = LocalDate.of(2026, 2, 17)
        val weekEnd = LocalDate.of(2026, 2, 23)

        val problems = listOf(
            ProblemRecordRow(1, 1, 10L, true, 95, LocalDateTime.of(2026, 2, 20, 10, 0)),
            ProblemRecordRow(2, 1, 10L, false, 62, LocalDateTime.of(2026, 2, 21, 10, 0))
        )

        val recites = listOf(
            ReciteRecordRow(1, 1, 10L, 88.0, LocalDateTime.of(2026, 2, 21, 11, 0)),
            ReciteRecordRow(2, 1, 10L, 92.0, LocalDateTime.of(2026, 2, 22, 11, 0))
        )

        val result = aggregator.aggregate(weekStart, weekEnd, problems, recites)

        assertEquals(2, result.totalProblems)
        assertEquals(1, result.correctProblems)
        assertEquals(2, result.totalRecites)
        assertEquals(7, result.dailyStats.size)
        assertEquals(90.0, result.avgReciteAccuracy)
        assertTrue(result.dailyStats.first { it.date == "2026-02-17" }.problems == 0)
        assertTrue(result.dailyStats.first { it.date == "2026-02-22" }.avgReciteAccuracy == 92.0)
    }
}
