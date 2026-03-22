package com.eduapp.backen.service

import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.LearningSpaceRow
import com.eduapp.backen.repository.SpaceCuratedContentRepository
import com.eduapp.backen.repository.SpaceCuratedContentRow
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
import kotlin.test.assertTrue

class SpaceCuratedContentServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val learningSpaceRepository = mockk<LearningSpaceRepository>()
    private val spaceCuratedContentRepository = mockk<SpaceCuratedContentRepository>()

    private val service = SpaceCuratedContentService(
        userRepository = userRepository,
        learningSpaceRepository = learningSpaceRepository,
        spaceCuratedContentRepository = spaceCuratedContentRepository
    )

    @Test
    fun `list should return direct curated content when current space has data`() {
        every { userRepository.ensureUser(3L) } just runs
        every { learningSpaceRepository.findByIdAndUser(23L, 3L, false) } returns spaceRow(
            id = 23L,
            name = "英语四六级冲刺空间",
            presetType = "CUSTOM"
        )
        every { spaceCuratedContentRepository.findEnabledBySpace(23L) } returns listOf(
            curatedRow(id = 1L, spaceId = 23L, title = "当前空间资料")
        )

        val result = service.list(spaceId = 23L, userId = 3L)

        assertEquals(1, result.size)
        assertEquals(23L, result.first().spaceId)
        assertEquals("当前空间资料", result.first().title)
        verify(exactly = 0) { learningSpaceRepository.listByUser(any()) }
    }

    @Test
    fun `list should normalize escaped newline markers in curated content`() {
        every { userRepository.ensureUser(3L) } just runs
        every { learningSpaceRepository.findByIdAndUser(23L, 3L, false) } returns spaceRow(
            id = 23L,
            name = "英语四六级冲刺空间",
            presetType = "CUSTOM"
        )
        every { spaceCuratedContentRepository.findEnabledBySpace(23L) } returns listOf(
            curatedRow(
                id = 101L,
                spaceId = 23L,
                title = "normalize check",
                summary = "lineA\\nlineB",
                content = "part1\\npart2/npart3\\r\\npart4"
            )
        )

        val result = service.list(spaceId = 23L, userId = 3L)

        assertEquals(1, result.size)
        assertEquals("lineA\nlineB", result.first().summary)
        assertEquals("part1\npart2\npart3\npart4", result.first().content)
    }

    @Test
    fun `list should fallback by inferred preset when current custom space has no data`() {
        every { userRepository.ensureUser(3L) } just runs
        every { learningSpaceRepository.findByIdAndUser(23L, 3L, false) } returns spaceRow(
            id = 23L,
            name = "英语四六级冲刺空间",
            presetType = "CUSTOM"
        )
        every { learningSpaceRepository.listByUser(3L) } returns listOf(
            spaceRow(id = 23L, name = "英语四六级冲刺空间", presetType = "CUSTOM"),
            spaceRow(id = 28L, name = "英语四六级冲刺空间", presetType = "CET"),
            spaceRow(id = 29L, name = "考研冲刺空间", presetType = "POSTGRAD")
        )
        every { spaceCuratedContentRepository.findEnabledBySpace(23L) } returns emptyList()
        every { spaceCuratedContentRepository.findEnabledBySpace(28L) } returns listOf(
            curatedRow(id = 11L, spaceId = 28L, title = "通关资料 A"),
            curatedRow(id = 12L, spaceId = 28L, title = "通关资料 B")
        )

        val result = service.list(spaceId = 23L, userId = 3L)

        assertEquals(2, result.size)
        assertTrue(result.all { it.spaceId == 28L })
        assertEquals("通关资料 A", result.first().title)
        verify(exactly = 1) { learningSpaceRepository.listByUser(3L) }
    }

    @Test
    fun `list should not fallback for true custom space`() {
        every { userRepository.ensureUser(3L) } just runs
        every { learningSpaceRepository.findByIdAndUser(33L, 3L, false) } returns spaceRow(
            id = 33L,
            name = "我的自定义空间",
            presetType = "CUSTOM"
        )
        every { spaceCuratedContentRepository.findEnabledBySpace(33L) } returns emptyList()

        val result = service.list(spaceId = 33L, userId = 3L)

        assertTrue(result.isEmpty())
        verify(exactly = 0) { learningSpaceRepository.listByUser(any()) }
    }

    private fun spaceRow(id: Long, name: String, presetType: String): LearningSpaceRow {
        return LearningSpaceRow(
            id = id,
            userId = 3L,
            name = name,
            presetType = presetType,
            goal = null,
            examDate = LocalDate.of(2026, 12, 20),
            isActive = id == 23L,
            isDeleted = false,
            createdAt = LocalDateTime.of(2026, 3, 1, 8, 0),
            updatedAt = LocalDateTime.of(2026, 3, 20, 8, 0)
        )
    }

    private fun curatedRow(
        id: Long,
        spaceId: Long,
        title: String,
        summary: String = "摘要",
        content: String = "内容"
    ): SpaceCuratedContentRow {
        return SpaceCuratedContentRow(
            id = id,
            spaceId = spaceId,
            category = "资料",
            title = title,
            summary = summary,
            content = content,
            tags = listOf("tag"),
            sortOrder = 10,
            isEnabled = true,
            updatedAt = LocalDateTime.of(2026, 3, 21, 10, 0)
        )
    }
}
