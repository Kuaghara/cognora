package org.example.front.pages.main

import kotlinx.datetime.LocalDate
import org.example.front.model.StudyPlanItem
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MainTodayPlanSectionTest {

    @Test
    fun `empty plans should produce empty today ticker`() {
        val section = buildMainTodayPlanSection(
            today = LocalDate.parse("2026-03-28"),
            plans = emptyList()
        )

        assertEquals(0, section.todayTaskCount)
        assertEquals(0, section.activeLongTermCount)
        assertEquals(0, section.weekPlannedCount)
        assertEquals(0, section.todayCreatedCount)
        assertTrue(section.tasks.isEmpty())
    }

    @Test
    fun `today ticker should keep only active tasks that cover today`() {
        val today = LocalDate.parse("2026-03-28")
        val section = buildMainTodayPlanSection(
            today = today,
            plans = listOf(
                plan(
                    id = 1,
                    planType = "RECITE",
                    title = "今日背诵",
                    startDate = "2026-03-28",
                    endDate = "2026-03-28",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-28T08:00:00"
                ),
                plan(
                    id = 2,
                    planType = "REVIEW",
                    title = "长期复盘",
                    startDate = "2026-03-25",
                    endDate = "2026-04-02",
                    isLongTerm = true,
                    status = "IN_PROGRESS",
                    createdAt = "2026-03-27T08:00:00"
                ),
                plan(
                    id = 3,
                    planType = "PHOTO",
                    title = "已完成任务",
                    startDate = "2026-03-28",
                    endDate = "2026-03-28",
                    isLongTerm = false,
                    status = "COMPLETED",
                    createdAt = "2026-03-28T09:00:00"
                ),
                plan(
                    id = 4,
                    planType = "PHOTO",
                    title = "未来任务",
                    startDate = "2026-03-29",
                    endDate = "2026-03-29",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-28T10:00:00"
                )
            )
        )

        assertEquals(2, section.todayTaskCount)
        assertEquals(1, section.completedTodayCount)
        assertEquals(1, section.activeLongTermCount)
        assertEquals(4, section.weekPlannedCount)
        assertEquals(3, section.todayCreatedCount)
        assertEquals(listOf(1L, 2L), section.tasks.map { it.id })
        assertEquals(listOf(1L, 2L, 3L), section.allTodayTasks.map { it.id })
        assertEquals(listOf(false, false, true), section.allTodayTasks.map { it.isCompleted })
        assertEquals("今日背诵", section.tasks.first().title)
        assertEquals("待开始", homeTaskStatusLabel(false))
        assertEquals("已完成", homeTaskStatusLabel(true))
    }

    private fun plan(
        id: Long,
        planType: String,
        title: String,
        startDate: String,
        endDate: String,
        isLongTerm: Boolean,
        status: String,
        createdAt: String
    ): StudyPlanItem {
        return StudyPlanItem(
            id = id,
            userId = 1L,
            planType = planType,
            title = title,
            startDate = startDate,
            endDate = endDate,
            isLongTerm = isLongTerm,
            status = status,
            createdAt = createdAt,
            updatedAt = createdAt
        )
    }
}
