package com.eduapp.backen.service

import com.eduapp.backen.dto.request.ReciteArticleUpsertRequest
import com.eduapp.backen.dto.response.ReciteArticleDto
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.ReciteArticleRepository
import com.eduapp.backen.repository.ReciteArticleRow
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.RequestIdContext
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

data class ReciteArticleGenerationResult(
    val article: ReciteArticleDto,
    val sourceLabel: String,
    val reciteReason: String
)

/** 背诵文章服务，管理用户自定义背诵文章的创建、查询、更新、软删除及AI自动生成。 */
@Service
class ReciteArticleService(
    private val userRepository: UserRepository,
    private val learningSpaceService: LearningSpaceService,
    private val reciteArticleRepository: ReciteArticleRepository,
    private val deepSeekClient: DeepSeekClient,
    private val objectMapper: ObjectMapper = ObjectMapper()
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 查询用户当前空间下的可见背诵文章列表。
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

    // 创建用户自定义背诵文章。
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

    // AI自动生成背诵文章并保存。
    fun generateAndCreate(userId: Long, prompt: String): ReciteArticleGenerationResult {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(userId)
        val spaceId = learningSpaceService.requireActiveSpaceId(userId)

        val safePrompt = prompt.trim().ifBlank { "生成一篇适合当前学习空间的背诵文章" }
        val generated = generateArticleContent(userId, safePrompt)

        val row = reciteArticleRepository.insert(
            userId = userId,
            spaceId = spaceId,
            title = normalizeTitle(generated.title),
            content = normalizeContent(generated.content),
            sourceLabel = generated.sourceLabel,
            isBuiltin = false
        )
        val result = ReciteArticleGenerationResult(
            article = toDto(row),
            sourceLabel = generated.sourceLabel,
            reciteReason = generated.reciteReason
        )

        log.info(
            "recite_articles_generate requestId={} userId={} spaceId={} articleId={} durationMs={}",
            RequestIdContext.get(),
            userId,
            spaceId,
            result.article.id,
            (System.nanoTime() - startNanos) / 1_000_000
        )
        return result
    }

    // 更新用户自定义背诵文章。
    fun update(articleId: Long, request: ReciteArticleUpsertRequest): ReciteArticleDto {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(request.userId)

        val existing = reciteArticleRepository.findById(articleId)
            ?: throw ResourceNotFoundException("文章不存在：文章编号=$articleId")
        validateOwnership(existing, request.userId, "修改")

        val updated = reciteArticleRepository.update(
            articleId = articleId,
            title = normalizeTitle(request.title),
            content = normalizeContent(request.content)
        ) ?: throw ResourceNotFoundException("文章不存在：文章编号=$articleId")
        log.info(
            "recite_articles_update requestId={} userId={} articleId={} durationMs={}",
            RequestIdContext.get(),
            request.userId,
            articleId,
            (System.nanoTime() - startNanos) / 1_000_000
        )
        return toDto(updated)
    }

    // 软删除用户自定义背诵文章。
    fun delete(articleId: Long, userId: Long) {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(userId)

        val existing = reciteArticleRepository.findById(articleId)
            ?: throw ResourceNotFoundException("文章不存在：文章编号=$articleId")
        validateOwnership(existing, userId, "删除")

        val deleted = reciteArticleRepository.softDelete(articleId)
        if (!deleted) {
            throw ResourceNotFoundException("文章不存在：文章编号=$articleId")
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
            throw BadRequestException("仅可${operation}自己的自定义文章")
        }
    }

    private fun normalizeTitle(raw: String): String {
        val value = raw.trim()
        if (value.isBlank()) throw BadRequestException("标题不能为空")
        return value
    }

    private fun normalizeContent(raw: String): String {
        val value = raw.trim()
        if (value.length < MIN_CONTENT_LENGTH) {
            throw BadRequestException("文章内容至少需要 20 个字")
        }
        return value
    }

    private fun generateArticleContent(userId: Long, prompt: String): GeneratedArticlePayload {
        val messages = listOf(
            DeepSeekMessage(
                role = "system",
                content = """
                    你是学习内容生成助手。
                    请严格输出 JSON，不要 Markdown，不要代码块。
                    返回字段：
                    - title
                    - content
                    - sourceLabel
                    - reciteReason
                    要求：
                    1. 内容适合一次背诵展示；
                    2. sourceLabel 统一使用“AI整理生成”；
                    3. reciteReason 说明这篇文章为什么适合背诵；
                    4. 不要生成公告、说明书或空泛模板。
                """.trimIndent()
            ),
            DeepSeekMessage(
                role = "user",
                content = "用户ID：$userId\n需求：$prompt"
            )
        )

        val raw = deepSeekClient.chatTextWithMeta(messages).content.orEmpty().trim()
        val node = runCatching { objectMapper.readTree(extractFirstJsonObject(raw) ?: raw) }.getOrNull()

        val title = node?.path("title")?.asText()?.trim().orEmpty()
        val content = node?.path("content")?.asText()?.trim().orEmpty()
        val reciteReason = node?.path("reciteReason")?.asText()?.trim().orEmpty()
        val sourceLabel = node?.path("sourceLabel")?.asText()?.trim().orEmpty().ifBlank { AI_SOURCE_LABEL }

        if (title.isBlank() || content.length < MIN_CONTENT_LENGTH) {
            throw BadRequestException("AI 生成背诵文章失败，请稍后重试")
        }

        return GeneratedArticlePayload(
            title = title.take(80),
            content = content,
            sourceLabel = sourceLabel.take(30),
            reciteReason = reciteReason.ifBlank { "这篇文章结构清晰，适合口述与记忆训练。" }.take(60)
        )
    }

    private fun extractFirstJsonObject(text: String): String? {
        val start = text.indexOf('{')
        if (start < 0) return null
        var depth = 0
        for (index in start until text.length) {
            when (text[index]) {
                '{' -> depth += 1
                '}' -> {
                    depth -= 1
                    if (depth == 0) return text.substring(start, index + 1)
                }
            }
        }
        return null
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
        private const val CUSTOM_SOURCE_LABEL = "自定义"
        private const val AI_SOURCE_LABEL = "AI整理生成"
    }

    private data class GeneratedArticlePayload(
        val title: String,
        val content: String,
        val sourceLabel: String,
        val reciteReason: String
    )
}
