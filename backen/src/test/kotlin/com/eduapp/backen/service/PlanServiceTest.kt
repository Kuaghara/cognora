package com.eduapp.backen.service

import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.repository.PlanRepository
import com.eduapp.backen.repository.StudyPlanRow
import com.eduapp.backen.repository.UserRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class PlanServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val planRepository = mockk<PlanRepository>()
    private val service = PlanService(userRepository, planRepository)

    @Test
    fun `create should fail when startDate is after endDate`() {
        every { userRepository.ensureUser(2L) } just runs

        assertFailsWith<BadRequestException> {
            service.create(
                PlanCreateRequest(
                    userId = 2L,
                    planType = "RECITE",
                    title = "背诵第一段",
                    startDate = LocalDate.of(2026, 3, 9),
                    endDate = LocalDate.of(2026, 3, 8),
                    isLongTerm = false
                )
            )
        }
    }

    @Test
    fun `create should fail when non long term date range is not same day`() {
        every { userRepository.ensureUser(2L) } just runs

        assertFailsWith<BadRequestException> {
            service.create(
                PlanCreateRequest(
                    userId = 2L,
                    planType = "PHOTO",
                    title = "今日拍题练习",
                    startDate = LocalDate.of(2026, 3, 8),
                    endDate = LocalDate.of(2026, 3, 9),
                    isLongTerm = false
                )
            )
        }
    }

    @Test
    fun `week query should use overlap range correctly`() {
        every { userRepository.ensureUser(2L) } just runs
        every {
            planRepository.findByWeekOverlap(
                2L,
                LocalDate.of(2026, 3, 2),
                LocalDate.of(2026, 3, 8)
            )
        } returns listOf(
            mockRow(
                id = 11L,
                startDate = LocalDate.of(2026, 3, 1),
                endDate = LocalDate.of(2026, 3, 5)
            )
        )

        val result = service.listByWeek(2L, LocalDate.of(2026, 3, 2))
        assertEquals("2026-03-02", result.weekStart)
        assertEquals("2026-03-08", result.weekEnd)
        assertEquals(1, result.tasks.size)

        verify(exactly = 1) {
            planRepository.findByWeekOverlap(
                2L,
                LocalDate.of(2026, 3, 2),
                LocalDate.of(2026, 3, 8)
            )
        }
    }

    @Test
    fun `today summary should calculate counts from repository`() {
        every { userRepository.ensureUser(2L) } just runs
        every { planRepository.countTodayTask(2L, LocalDate.of(2026, 3, 8)) } returns 3
        every { planRepository.countActiveLongTerm(2L, LocalDate.of(2026, 3, 8)) } returns 1
        every {
            planRepository.countWeekPlanned(
                2L,
                LocalDate.of(2026, 3, 2),
                LocalDate.of(2026, 3, 8)
            )
        } returns 5
        every { planRepository.countCreatedOnDate(2L, LocalDate.of(2026, 3, 8)) } returns 2

        val summary = service.todaySummary(2L, LocalDate.of(2026, 3, 8))
        assertEquals(3, summary.todayTaskCount)
        assertEquals(1, summary.activeLongTermCount)
        assertEquals(5, summary.weekPlannedCount)
        assertEquals(2, summary.todayCreatedCount)
    }

    private fun mockRow(
        id: Long,
        startDate: LocalDate,
        endDate: LocalDate
    ): StudyPlanRow = StudyPlanRow(
        id = id,
        userId = 2L,
        planType = "RECITE",
        title = "示例计划",
        startDate = startDate,
        endDate = endDate,
        isLongTerm = true,
        status = "PENDING",
        source = "MANUAL",
        createdAt = LocalDateTime.of(2026, 3, 8, 10, 0),
        updatedAt = LocalDateTime.of(2026, 3, 8, 10, 0)
    )
}
