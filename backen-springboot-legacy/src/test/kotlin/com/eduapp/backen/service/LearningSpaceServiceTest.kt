package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceCreateRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.NoActiveSpaceException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.LearningSpaceRow
import com.eduapp.backen.repository.UserRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class LearningSpaceServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val learningSpaceRepository = mockk<LearningSpaceRepository>()
    private val clock: Clock = Clock.fixed(Instant.parse("2026-03-11T00:00:00Z"), ZoneOffset.UTC)
    private val service = LearningSpaceService(userRepository, learningSpaceRepository, clock)

    @Test
    fun `create should auto activate when no active space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.existsByName(2L, "中考冲刺", null) } returns false
        every { learningSpaceRepository.findActiveByUser(2L) } returns null
        every {
            learningSpaceRepository.create(
                userId = 2L,
                name = "中考冲刺",
                presetType = "CUSTOM",
                goal = "数学提分",
                examDate = LocalDate.of(2026, 6, 20),
                activate = true
            )
        } returns mockRow(id = 11L, isActive = true)

        val created = service.create(
            SpaceCreateRequest(
                userId = 2L,
                name = "中考冲刺",
                goal = "数学提分",
                examDate = LocalDate.of(2026, 6, 20)
            )
        )

        assertEquals(11L, created.id)
        assertEquals("CUSTOM", created.templateType)
        assertTrue(created.isActive)
    }

    @Test
    fun `create preset template should auto use default name when name missing`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.existsByName(2L, "考研冲刺空间", null) } returns false
        every { learningSpaceRepository.findActiveByUser(2L) } returns mockRow(id = 9L, isActive = true)
        every {
            learningSpaceRepository.create(
                userId = 2L,
                name = "考研冲刺空间",
                presetType = "POSTGRAD",
                goal = null,
                examDate = null,
                activate = false
            )
        } returns mockRow(id = 12L, isActive = false, presetType = "POSTGRAD", name = "考研冲刺空间")

        val created = service.create(
            SpaceCreateRequest(
                userId = 2L,
                name = null,
                templateType = "POSTGRAD"
            )
        )

        assertEquals(12L, created.id)
        assertEquals("POSTGRAD", created.templateType)
        assertEquals("考研冲刺空间", created.name)
    }

    @Test
    fun `create preset template should append suffix when default name exists`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.existsByName(2L, "英语四六级冲刺空间", null) } returns true
        every { learningSpaceRepository.existsByName(2L, "英语四六级冲刺空间 2", null) } returns false
        every { learningSpaceRepository.findActiveByUser(2L) } returns null
        every {
            learningSpaceRepository.create(
                userId = 2L,
                name = "英语四六级冲刺空间 2",
                presetType = "CET",
                goal = null,
                examDate = null,
                activate = true
            )
        } returns mockRow(
            id = 13L,
            isActive = true,
            presetType = "CET",
            name = "英语四六级冲刺空间 2"
        )

        val created = service.create(
            SpaceCreateRequest(
                userId = 2L,
                templateType = "CET"
            )
        )

        assertEquals("英语四六级冲刺空间 2", created.name)
        assertEquals("CET", created.templateType)
    }

    @Test
    fun `activate should switch to target space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.activate(99L, 2L) } returns mockRow(id = 99L, isActive = true)

        val active = service.activate(99L, 2L)
        assertEquals(99L, active.id)
        assertTrue(active.isActive)
    }

    @Test
    fun `delete active space should auto activate latest other space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.softDelete(50L, 2L) } returns mockRow(id = 50L, isActive = true)
        every { learningSpaceRepository.activateMostRecentlyUpdated(2L) } returns mockRow(id = 60L, isActive = true)

        val result = service.delete(50L, 2L)
        assertTrue(result.deleted)
        assertEquals(50L, result.id)
        verify(exactly = 1) { learningSpaceRepository.activateMostRecentlyUpdated(2L) }
    }

    @Test
    fun `clearCountdown should clear goal and examDate`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockRow(id = 11L, isActive = true)
        every {
            learningSpaceRepository.update(
                id = 11L,
                userId = 2L,
                name = any(),
                goal = null,
                examDate = null
            )
        } returns mockRow(id = 11L, isActive = true).copy(goal = null, examDate = null)

        val updated = service.clearCountdown(spaceId = 11L, userId = 2L)

        assertEquals(11L, updated.id)
        assertEquals(null, updated.goal)
        assertEquals(null, updated.examDate)
    }

    @Test
    fun `requireActiveSpaceId should throw when no active space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findActiveByUser(2L) } returns null

        assertFailsWith<NoActiveSpaceException> {
            service.requireActiveSpaceId(2L)
        }
    }

    @Test
    fun `update should keep existing name when request name is null`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceRepository.findByIdAndUser(11L, 2L, false) } returns mockRow(id = 11L, isActive = true)
        every { learningSpaceRepository.existsByName(2L, "默认学习空间", 11L) } returns false
        every {
            learningSpaceRepository.update(
                id = 11L,
                userId = 2L,
                name = "默认学习空间",
                goal = "新目标",
                examDate = LocalDate.of(2026, 6, 20)
            )
        } returns mockRow(id = 11L, isActive = true)

        val updated = service.update(
            11L,
            SpaceUpdateRequest(
                userId = 2L,
                name = null,
                goal = "新目标",
                examDate = LocalDate.of(2026, 6, 20)
            )
        )
        assertEquals(11L, updated.id)
    }

    @Test
    fun `create should require goal when exam date is provided`() {
        every { userRepository.ensureUser(2L) } just runs

        assertFailsWith<BadRequestException> {
            service.create(
                SpaceCreateRequest(
                    userId = 2L,
                    name = "中考冲刺",
                    goal = "   ",
                    examDate = LocalDate.of(2026, 6, 20)
                )
            )
        }
    }

    private fun mockRow(
        id: Long,
        isActive: Boolean,
        presetType: String = "CUSTOM",
        name: String = "默认学习空间"
    ): LearningSpaceRow = LearningSpaceRow(
        id = id,
        userId = 2L,
        name = name,
        presetType = presetType,
        goal = "数学提升",
        examDate = LocalDate.of(2026, 6, 20),
        isActive = isActive,
        isDeleted = false,
        createdAt = LocalDateTime.of(2026, 3, 1, 8, 0),
        updatedAt = LocalDateTime.of(2026, 3, 10, 8, 0)
    )
}
