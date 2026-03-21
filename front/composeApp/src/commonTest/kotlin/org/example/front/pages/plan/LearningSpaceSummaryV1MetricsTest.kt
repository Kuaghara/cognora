package org.example.front.pages.plan

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import org.example.front.model.DailyStat
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem

class LearningSpaceSummaryV1MetricsTest {

    @Test
    fun `summary source date should parse timestamp and date text`() {
        assertNotNull(parseSummarySourceDate("2026-03-21"))
        assertNotNull(parseSummarySourceDate("2026-03-21T10:11:12"))
        assertNotNull(parseSummarySourceDate("2026-03-21 10:11:12"))
    }

    @Test
    fun `v1 daily metrics should follow agreed data source`() {
        val days = listOf(
            parseIsoDate("2026-03-15")!!,
            parseIsoDate("2026-03-16")!!,
            parseIsoDate("2026-03-17")!!,
            parseIsoDate("2026-03-18")!!,
            parseIsoDate("2026-03-19")!!,
            parseIsoDate("2026-03-20")!!,
            parseIsoDate("2026-03-21")!!
        )
        val wrongBook = listOf(
            WrongBookItem(
                id = 1L,
                questionText = "q1",
                wrongAnswer = "a1",
                correctAnswer = "a2",
                knowledgeTag = "math",
                errorCount = 1,
                updatedAt = "2026-03-20T08:10:00"
            ),
            WrongBookItem(
                id = 2L,
                questionText = "q2",
                wrongAnswer = "a1",
                correctAnswer = "a2",
                knowledgeTag = "eng",
                errorCount = 1,
                updatedAt = "2026-03-20 20:10:00"
            )
        )
        val report = WeeklyReport(
            weekStart = "2026-03-17",
            weekEnd = "2026-03-23",
            totalProblems = 0,
            correctProblems = 0,
            totalRecites = 3,
            avgReciteAccuracy = 88.0,
            dailyStats = listOf(
                DailyStat(
                    date = "2026-03-20",
                    problems = 0,
                    correctProblems = 0,
                    recites = 3,
                    avgReciteAccuracy = 88.0
                )
            )
        )
        val plans = listOf(
            StudyPlanItem(
                id = 1L,
                userId = 9L,
                planType = "REVIEW",
                title = "done 1",
                startDate = "2026-03-20",
                endDate = "2026-03-20",
                isLongTerm = false,
                status = "COMPLETED",
                createdAt = "2026-03-20",
                updatedAt = "2026-03-20"
            ),
            StudyPlanItem(
                id = 2L,
                userId = 9L,
                planType = "REVIEW",
                title = "done 2",
                startDate = "2026-03-18",
                endDate = "2026-03-20",
                isLongTerm = true,
                status = "DONE",
                createdAt = "2026-03-18",
                updatedAt = "2026-03-20"
            ),
            StudyPlanItem(
                id = 3L,
                userId = 9L,
                planType = "REVIEW",
                title = "pending",
                startDate = "2026-03-20",
                endDate = "2026-03-20",
                isLongTerm = false,
                status = "PENDING",
                createdAt = "2026-03-20",
                updatedAt = "2026-03-20"
            )
        )

        val dailyMetrics = buildV1SummaryDailyMetrics(
            days = days,
            wrongBook = wrongBook,
            weeklyReport = report,
            plans = plans
        )
        val day20260320 = dailyMetrics.first { it.date == parseIsoDate("2026-03-20") }

        assertEquals(2, day20260320.photoWrongbookAddedCount)
        assertEquals(3, day20260320.reciteCount)
        assertEquals(2, day20260320.completedTaskCount)
    }
}
