package com.eduapp.backen.service

import com.eduapp.backen.dto.request.ReciteArticleUpsertRequest
import com.eduapp.backen.dto.response.ReciteArticleDto
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.ReciteArticleRepository
import com.eduapp.backen.repository.ReciteArticleRow
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class ReciteArticleService(
    private val userRepository: UserRepository,
    private val learningSpaceService: LearningSpaceService,
    private val reciteArticleRepository: ReciteArticleRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun listByUser(userId: Long): List<ReciteArticleDto> {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(userId)
        val spaceId = learningSpaceService.requireActiveSpaceId(userId)
        val result = reciteArticleRepository.findVisibleByUser(userId, spaceId).map(::toDto)
        log.info(
            "recite_articles_list requestId={} userId={} spaceId={} count={} durationMs={}",
            RequestIdContext.get(),
            userId,
            spaceId,
            result.size,
            (System.nanoTime() - startNanos) / 1_000_000
        )
        return result
    }

    fun create(request: ReciteArticleUpsertRequest): ReciteArticleDto {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(request.userId)
        val spaceId = learningSpaceService.requireActiveSpaceId(request.userId)

        val normalizedTitle = normalizeTitle(request.title)
        val normalizedContent = normalizeContent(request.content)

        val row = reciteArticleRepository.insert(
            userId = request.userId,
            spaceId = spaceId,
            title = normalizedTitle,
            content = normalizedContent,
            sourceLabel = CUSTOM_SOURCE_LABEL,
            isBuiltin = false
        )
        val result = toDto(row)

        log.info(
            "recite_articles_create requestId={} userId={} spaceId={} articleId={} durationMs={}",
            RequestIdContext.get(),
            request.userId,
            spaceId,
            result.id,
            (System.nanoTime() - startNanos) / 1_000_000
        )
        return result
    }

    fun update(articleId: Long, request: ReciteArticleUpsertRequest): ReciteArticleDto {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(request.userId)

        val existing = reciteArticleRepository.findById(articleId)
            ?: throw ResourceNotFoundException("\u6587\u7ae0\u4e0d\u5b58\u5728\uff1aarticleId=$articleId")
        validateOwnership(existing, request.userId, "\u4fee\u6539")

        val updated = reciteArticleRepository.update(
            articleId = articleId,
            title = normalizeTitle(request.title),
            content = normalizeContent(request.content)
        ) ?: throw ResourceNotFoundException("\u6587\u7ae0\u4e0d\u5b58\u5728\uff1aarticleId=$articleId")
        log.info(
            "recite_articles_update requestId={} userId={} articleId={} durationMs={}",
            RequestIdContext.get(),
            request.userId,
            articleId,
            (System.nanoTime() - startNanos) / 1_000_000
        )
        return toDto(updated)
    }

    fun delete(articleId: Long, userId: Long) {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(userId)

        val existing = reciteArticleRepository.findById(articleId)
            ?: throw ResourceNotFoundException("\u6587\u7ae0\u4e0d\u5b58\u5728\uff1aarticleId=$articleId")
        validateOwnership(existing, userId, "\u5220\u9664")

        val deleted = reciteArticleRepository.softDelete(articleId)
        if (!deleted) {
            throw ResourceNotFoundException("\u6587\u7ae0\u4e0d\u5b58\u5728\uff1aarticleId=$articleId")
        }
        log.info(
            "recite_articles_delete requestId={} userId={} articleId={} durationMs={}",
            RequestIdContext.get(),
            userId,
            articleId,
            (System.nanoTime() - startNanos) / 1_000_000
        )
    }

    private fun validateOwnership(article: ReciteArticleRow, userId: Long, operation: String) {
        if (article.userId != userId) {
            throw BadRequestException("\u4ec5\u53ef$operation\u81ea\u5df1\u7684\u81ea\u5b9a\u4e49\u6587\u7ae0")
        }
    }

    private fun normalizeTitle(raw: String): String {
        val value = raw.trim()
        if (value.isBlank()) throw BadRequestException("\u6807\u9898\u4e0d\u80fd\u4e3a\u7a7a")
        return value
    }

    private fun normalizeContent(raw: String): String {
        val value = raw.trim()
        if (value.length < MIN_CONTENT_LENGTH) {
            throw BadRequestException("\u6587\u7ae0\u5185\u5bb9\u81f3\u5c11\u9700\u8981 20 \u4e2a\u5b57")
        }
        return value
    }

    private fun toDto(row: ReciteArticleRow): ReciteArticleDto = ReciteArticleDto(
        id = row.id,
        userId = row.userId,
        title = row.title,
        content = row.content,
        createdAt = row.createdAt.toString(),
        updatedAt = row.updatedAt.toString()
    )

    companion object {
        private const val MIN_CONTENT_LENGTH = 20
        private const val CUSTOM_SOURCE_LABEL = "\u81ea\u5b9a\u4e49"
    }
}
