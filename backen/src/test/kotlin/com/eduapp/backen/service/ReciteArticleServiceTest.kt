package com.eduapp.backen.service

import com.eduapp.backen.dto.request.ReciteArticleUpsertRequest
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.repository.ReciteArticleRepository
import com.eduapp.backen.repository.ReciteArticleRow
import com.eduapp.backen.repository.UserRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ReciteArticleServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val reciteArticleRepository = mockk<ReciteArticleRepository>()
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val service = ReciteArticleService(userRepository, learningSpaceService, reciteArticleRepository, deepSeekClient)
    private val now = LocalDateTime.of(2026, 3, 8, 10, 0, 0)

    @Test
    fun `create should persist custom article in active space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 201L
        every { reciteArticleRepository.insert(any(), any(), any(), any(), any(), any()) } answers {
            ReciteArticleRow(
                id = 101L,
                userId = firstArg(),
                spaceId = secondArg(),
                title = arg(2),
                content = arg(3),
                sourceLabel = arg(4),
                isBuiltin = arg(5),
                isDeleted = false,
                createdAt = now,
                updatedAt = now
            )
        }

        val result = service.create(
            ReciteArticleUpsertRequest(
                userId = 2L,
                title = "  六级写作首段模板  ",
                content = "  This article is long enough to satisfy the minimum length and should be trimmed before saving.  "
            )
        )

        assertEquals(101L, result.id)
        assertEquals(2L, result.userId)
        assertEquals("六级写作首段模板", result.title)
        assertEquals(
            "This article is long enough to satisfy the minimum length and should be trimmed before saving.",
            result.content
        )
        verify(exactly = 1) {
            reciteArticleRepository.insert(
                2L,
                201L,
                "六级写作首段模板",
                "This article is long enough to satisfy the minimum length and should be trimmed before saving.",
                "自定义",
                false
            )
        }
    }

    @Test
    fun `list should return visible articles in active space`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 301L
        every { reciteArticleRepository.findVisibleByUser(2L, 301L) } returns listOf(
            ReciteArticleRow(
                id = 102L,
                userId = 2L,
                spaceId = 301L,
                title = "考研英语长难句",
                content = "This passage is dedicated to postgraduate English practice and is long enough for recitation.",
                sourceLabel = "自定义",
                isBuiltin = false,
                isDeleted = false,
                createdAt = now,
                updatedAt = now
            )
        )

        val result = service.listByUser(2L)

        assertEquals(1, result.size)
        assertEquals(2L, result[0].userId)
        assertEquals("考研英语长难句", result[0].title)
        verify(exactly = 1) { reciteArticleRepository.findVisibleByUser(2L, 301L) }
    }

    @Test
    fun `update should fail when article does not belong to user`() {
        every { userRepository.ensureUser(2L) } just runs
        every { reciteArticleRepository.findById(201L) } returns ReciteArticleRow(
            id = 201L,
            userId = 9L,
            spaceId = 301L,
            title = "他人文章",
            content = "This content is long enough to satisfy the validation rule for custom article updates.",
            sourceLabel = "自定义",
            isBuiltin = false,
            isDeleted = false,
            createdAt = now,
            updatedAt = now
        )

        assertFailsWith<BadRequestException> {
            service.update(
                201L,
                ReciteArticleUpsertRequest(
                    userId = 2L,
                    title = "尝试越权修改",
                    content = "This content is long enough to satisfy the validation rule for custom article updates."
                )
            )
        }
        verify(exactly = 0) { reciteArticleRepository.update(any(), any(), any()) }
    }

    @Test
    fun `delete should soft delete article`() {
        every { userRepository.ensureUser(2L) } just runs
        every { reciteArticleRepository.findById(301L) } returns ReciteArticleRow(
            id = 301L,
            userId = 2L,
            spaceId = 201L,
            title = "待删除文章",
            content = "This content is long enough to satisfy the validation rule for deleting custom articles.",
            sourceLabel = "自定义",
            isBuiltin = false,
            isDeleted = false,
            createdAt = now,
            updatedAt = now
        )
        every { reciteArticleRepository.softDelete(301L) } returns true

        service.delete(301L, 2L)

        verify(exactly = 1) { reciteArticleRepository.softDelete(301L) }
    }

    @Test
    fun `generate should create ai article in active space and return recite reason`() {
        every { userRepository.ensureUser(2L) } just runs
        every { learningSpaceService.requireActiveSpaceId(2L) } returns 201L
        every { deepSeekClient.chatTextWithMeta(any()) } returns DeepSeekCallResult(
            content = """
                {
                  "title":"四六级写作观点表达训练",
                  "content":"With the rapid development of digital education, students are expected to learn more actively and independently. In my view, effective learning depends not only on access to information, but also on continuous review and disciplined practice.",
                  "sourceLabel":"AI整理生成",
                  "reciteReason":"这篇材料句式清晰，适合练习观点表达和长句停连。"
                }
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 320
        )
        every { reciteArticleRepository.insert(any(), any(), any(), any(), any(), any()) } answers {
            ReciteArticleRow(
                id = 501L,
                userId = firstArg(),
                spaceId = secondArg(),
                title = arg(2),
                content = arg(3),
                sourceLabel = arg(4),
                isBuiltin = arg(5),
                isDeleted = false,
                createdAt = now,
                updatedAt = now
            )
        }

        val result = service.generateAndCreate(
            userId = 2L,
            prompt = "给我生成一篇适合四六级空间的背诵文章"
        )

        assertEquals(501L, result.article.id)
        assertEquals("四六级写作观点表达训练", result.article.title)
        assertEquals("这篇材料句式清晰，适合练习观点表达和长句停连。", result.reciteReason)
        verify(exactly = 1) {
            reciteArticleRepository.insert(
                2L,
                201L,
                "四六级写作观点表达训练",
                any(),
                "AI整理生成",
                false
            )
        }
    }
}
