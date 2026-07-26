package com.eduapp.backen.service

import com.eduapp.backen.repository.ReciteRecordDetailRow
import com.eduapp.backen.repository.ReciteRecordRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class ReciteServiceTest {
    private val reciteRecordRepository = mockk<ReciteRecordRepository>()
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val reciteService = ReciteService(reciteRecordRepository, learningSpaceService)

    @Test
    fun `should sort history by created time descending`() {
        val now = LocalDateTime.of(2026, 3, 3, 16, 20, 11)
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 10L
        every { reciteRecordRepository.findRecentByUser(2L, 10L, 20) } returns listOf(
            ReciteRecordDetailRow(
                id = 101,
                userId = 2L,
                spaceId = 10L,
                referenceText = "第一段文本",
                accuracy = 70.12,
                missingWords = listOf("词1"),
                wrongWords = listOf("词A"),
                createdAt = now.minusMinutes(3)
            ),
            ReciteRecordDetailRow(
                id = 102,
                userId = 2L,
                spaceId = 10L,
                referenceText = "第二段文本".repeat(10),
                accuracy = 88.88,
                missingWords = listOf("词2", "词3"),
                wrongWords = emptyList(),
                createdAt = now
            )
        )

        val result = reciteService.listHistory(2L, 20)

        assertEquals(2, result.size)
        assertEquals(102L, result[0].id)
        assertEquals(88.9, result[0].accuracy)
        assertEquals(2, result[0].missingCount)
        assertEquals(0, result[0].wrongCount)
        assertEquals(true, result[0].referencePreview.endsWith("..."))
    }

    @Test
    fun `should cap limit to 50`() {
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 10L
        every { reciteRecordRepository.findRecentByUser(2L, 10L, 50) } returns emptyList()

        reciteService.listHistory(2L, 100)

        verify(exactly = 1) { reciteRecordRepository.findRecentByUser(2L, 10L, 50) }
    }
}
