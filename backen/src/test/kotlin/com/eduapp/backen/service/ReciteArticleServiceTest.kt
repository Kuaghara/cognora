package com.eduapp.backen.service

import com.eduapp.backen.dto.request.ReciteArticleUpsertRequest
import com.eduapp.backen.exception.BadRequestException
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
    private val reciteArticleRepository = mockk<ReciteArticleRepository>()
    private val service = ReciteArticleService(userRepository, reciteArticleRepository)
    private val now = LocalDateTime.of(2026, 3, 8, 10, 0, 0)

    @Test
    fun `create should persist custom article successfully`() {
        every { userRepository.ensureUser(2L) } just runs
        every { reciteArticleRepository.insert(any(), any(), any(), any(), any()) } answers {
            ReciteArticleRow(
                id = 101L,
                userId = firstArg(),
                title = secondArg(),
                content = thirdArg(),
                sourceLabel = arg(3),
                isBuiltin = arg(4),
                isDeleted = false,
                createdAt = now,
                updatedAt = now
            )
        }

        val result = service.create(
            ReciteArticleUpsertRequest(
                userId = 2L,
                title = "  我的背诵文章  ",
                content = "  这是一个用于后端持久化测试的背诵文章内容，长度超过二十个字。  "
            )
        )

        assertEquals(101L, result.id)
        assertEquals(2L, result.userId)
        assertEquals("我的背诵文章", result.title)
        assertEquals("这是一个用于后端持久化测试的背诵文章内容，长度超过二十个字。", result.content)
        verify(exactly = 1) {
            reciteArticleRepository.insert(
                2L,
                "我的背诵文章",
                "这是一个用于后端持久化测试的背诵文章内容，长度超过二十个字。",
                "自定义",
                false
            )
        }
    }

    @Test
    fun `list should return visible articles by user`() {
        every { userRepository.ensureUser(2L) } just runs
        every { reciteArticleRepository.findVisibleByUser(2L) } returns listOf(
            ReciteArticleRow(
                id = 102L,
                userId = 2L,
                title = "篇目A",
                content = "这是一段满足长度要求的内容这是一段满足长度要求的内容。",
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
        assertEquals("篇目A", result[0].title)
    }

    @Test
    fun `update should fail when article does not belong to user`() {
        every { userRepository.ensureUser(2L) } just runs
        every { reciteArticleRepository.findById(201L) } returns ReciteArticleRow(
            id = 201L,
            userId = 9L,
            title = "他人文章",
            content = "这是一段满足长度要求的内容这是一段满足长度要求的内容。",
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
                    content = "这是一段满足长度要求的内容这是一段满足长度要求的内容。"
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
            title = "待删除",
            content = "这是一段满足长度要求的内容这是一段满足长度要求的内容。",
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
}
