package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.dto.response.RecommendationResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.RecommendationRow
import com.eduapp.backen.repository.KnowledgeTagRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRow
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 推荐题单服务，提供基于知识标签的AI推荐生成、规则推荐兜底和弱项自动推题。
 */
@Service
class RecommendationService(
    private val userRepository: UserRepository,
    private val learningSpaceService: LearningSpaceService,
    private val wrongBookRepository: WrongBookRepository,
    private val knowledgeTagRepository: KnowledgeTagRepository,
    private val recommendationRepository: RecommendationRepository,
    private val deepSeekClient: DeepSeekClient,
    private val deepSeekProperties: DeepSeekProperties,
    private val objectMapper: ObjectMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 刷新用户推荐缓存，基于错题标签生成兜底推荐并写入历史
    fun refreshRecommendations(userId: Long): List<RecommendationDraft> {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        val wrongItems = wrongBookRepository.findByUser(userId, activeSpaceId)
        val fallback = buildFallbackDrafts(
            userId = userId,
            selectedTags = wrongItems.flatMap { parseKnowledgeTags(it.knowledgeTag) }.ifEmpty { listOf(DEFAULT_TAG) },
            count = 3,
            wrongItems = wrongItems
        )
        recommendationRepository.insertBatchForUser(userId, activeSpaceId, fallback)
        recommendationRepository.trimOverflow(userId, activeSpaceId, MAX_HISTORY_ROWS)
        return fallback
    }

    // 根据指定知识标签生成推荐题单，AI优先、规则兜底
    fun generateByTags(userId: Long, knowledgeTags: List<String>, count: Int): List<RecommendationResponse> {
        val startNs = System.nanoTime()
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)

        val selectedTags = knowledgeTags
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        if (selectedTags.isEmpty()) {
            throw BadRequestException("知识点标签不能为空")
        }

        val safeCount = count.coerceIn(1, 10)
        val wrongItems = wrongBookRepository.findByUser(userId, activeSpaceId)
        val (drafts, source) = generateAiFirstDrafts(
            userId = userId,
            selectedTags = selectedTags,
            count = safeCount,
            wrongItems = wrongItems
        )

        val savedRows = recommendationRepository.insertBatchForUser(userId, activeSpaceId, drafts)
        recommendationRepository.trimOverflow(userId, activeSpaceId, MAX_HISTORY_ROWS)

        log.info(
            "recommendation_generate userId={} knowledgeTags={} source={} insertedCount={} durationMs={}",
            userId,
            selectedTags.joinToString(","),
            source,
            savedRows.size,
            elapsedMs(startNs)
        )

        return savedRows.map(::toResponse)
    }

    // 根据用户薄弱知识标签自动推题
    fun generateForWeakTags(userId: Long, count: Int): List<RecommendationResponse> {
        userRepository.ensureUser(userId)
        val selectedTags = knowledgeTagRepository.listByUser(userId)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(count.coerceIn(1, 10))
        if (selectedTags.isEmpty()) {
            throw BadRequestException("当前空间暂无可用于推题的薄弱知识点")
        }
        return generateByTags(
            userId = userId,
            knowledgeTags = selectedTags,
            count = count
        )
    }

    // 删除指定推荐题
    fun deleteRecommendation(userId: Long, recommendationId: Long): Boolean {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        val deleted = recommendationRepository.deleteByIdAndUser(recommendationId, userId, activeSpaceId)
        if (!deleted) {
            throw ResourceNotFoundException("\u63a8\u8350\u9898\u4e0d\u5b58\u5728\u6216\u65e0\u6743\u9650\u8bbf\u95ee")
        }
        return true
    }

    // 查询用户当前空间的所有推荐
    fun list(userId: Long): List<RecommendationResponse> {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        return recommendationRepository.findByUser(userId, activeSpaceId).map(::toResponse)
    }

    private fun generateAiFirstDrafts(
        userId: Long,
        selectedTags: List<String>,
        count: Int,
        wrongItems: List<WrongBookRow>
    ): Pair<List<RecommendationDraft>, String> {
        val aiDrafts = generateByAiOrNull(userId, selectedTags, count, wrongItems)
        if (!aiDrafts.isNullOrEmpty()) {
            return aiDrafts to "AI"
        }
        return buildFallbackDrafts(userId, selectedTags, count, wrongItems) to "FALLBACK"
    }

    private fun generateByAiOrNull(
        userId: Long,
        selectedTags: List<String>,
        count: Int,
        wrongItems: List<WrongBookRow>
    ): List<RecommendationDraft>? {
        if (deepSeekProperties.apiKey.isBlank()) return null

        val grade = userRepository.findById(userId)?.grade?.trim().orEmpty()
        val messages = listOf(
            DeepSeekMessage(role = "system", content = AI_SYSTEM_PROMPT),
            DeepSeekMessage(
                role = "user",
                content = buildAiUserPrompt(
                    selectedTags = selectedTags,
                    count = count,
                    grade = grade,
                    wrongSummary = buildWrongSummary(wrongItems)
                )
            )
        )

        val result = runCatching { deepSeekClient.chatTextWithMeta(messages) }.getOrNull() ?: return null
        if (!result.isSuccess) {
            log.warn(
                "recommendation_ai_call_failed userId={} model={} errorType={} retryCount={} message={}",
                userId,
                result.model,
                result.errorType,
                result.retryCount,
                result.errorMessage
            )
            return null
        }

        val parsed = parseAiDrafts(
            raw = result.content.orEmpty(),
            userId = userId,
            selectedTags = selectedTags,
            count = count,
            wrongItems = wrongItems
        )
        if (parsed.isEmpty()) {
            log.warn(
                "recommendation_ai_parse_failed userId={} model={} retryCount={} rawLength={}",
                userId,
                result.model,
                result.retryCount,
                result.content?.length ?: 0
            )
            return null
        }

        return parsed
    }

    private fun parseAiDrafts(
        raw: String,
        userId: Long,
        selectedTags: List<String>,
        count: Int,
        wrongItems: List<WrongBookRow>
    ): List<RecommendationDraft> {
        val selectedSet = selectedTags.toSet()
        val root = parseAiJson(raw) ?: return emptyList()
        val array = when {
            root.isArray -> root
            root.has("items") && root.path("items").isArray -> root.path("items")
            root.has("recommendations") && root.path("recommendations").isArray -> root.path("recommendations")
            else -> null
        } ?: return emptyList()

        val drafts = mutableListOf<RecommendationDraft>()
        array.forEachIndexed { index, node ->
            if (drafts.size >= count) return@forEachIndexed

            val questionText = node.path("questionText").asText("").trim()
            if (questionText.isBlank()) return@forEachIndexed

            val rawTag = node.path("knowledgeTag").asText("").trim()
            val knowledgeTag = normalizeTag(rawTag, selectedTags, selectedSet, index)
            val reason = node.path("reason").asText("").trim()
                .ifBlank { "\u9488\u5bf9$knowledgeTag\u8fdb\u884c\u5b9a\u5411\u5de9\u56fa\u3002" }
                .take(40)
            val answerText = normalizeAnswerText(
                rawAnswer = node.path("answerText").asText(""),
                knowledgeTag = knowledgeTag,
                wrongItems = wrongItems
            )
            val priority = parsePriority(node.path("priority"), index)

            drafts += RecommendationDraft(
                userId = userId,
                questionText = questionText.take(MAX_QUESTION_TEXT_LEN),
                knowledgeTag = knowledgeTag,
                reason = reason,
                answerText = answerText,
                priority = priority
            )
        }

        return drafts
    }

    private fun buildFallbackDrafts(
        userId: Long,
        selectedTags: List<String>,
        count: Int,
        wrongItems: List<WrongBookRow>
    ): List<RecommendationDraft> {
        if (selectedTags.isEmpty() || count <= 0) return emptyList()

        val sampleByTag = wrongItems
            .flatMap { row -> parseKnowledgeTags(row.knowledgeTag).map { tag -> tag to row } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, rows) -> rows.maxByOrNull { it.errorCount } }

        return (0 until count).map { index ->
            val tag = selectedTags[index % selectedTags.size]
            val sampleRow = sampleByTag[tag]
            val sample = sampleRow?.questionText?.take(26).orEmpty()
            val questionText = if (sample.isNotBlank()) {
                "\u3010$tag\u3011\u5de9\u56fa\u7ec3\u4e60\uff1a\u56f4\u7ed5\u201c$sample\u201d\u8bbe\u8ba1\u4e00\u9898\u5e76\u5b8c\u6210\u6c42\u89e3\u3002"
            } else {
                "\u3010$tag\u3011\u5de9\u56fa\u7ec3\u4e60\uff1a\u8bf7\u5b8c\u6210\u4e00\u9053\u57fa\u7840\u5230\u8fdb\u9636\u7684\u5206\u5c42\u7ec3\u4e60\u3002"
            }
            val answerText = normalizeAnswerText(
                rawAnswer = sampleRow?.correctAnswer.orEmpty(),
                knowledgeTag = tag,
                wrongItems = wrongItems
            )

            RecommendationDraft(
                userId = userId,
                questionText = questionText.take(MAX_QUESTION_TEXT_LEN),
                knowledgeTag = tag,
                reason = "AI\u6682\u4e0d\u53ef\u7528\uff0c\u5148\u8fdb\u884c$tag\u5b9a\u5411\u5de9\u56fa\u3002",
                answerText = answerText,
                priority = defaultPriority(index)
            )
        }
    }

    private fun buildAiUserPrompt(
        selectedTags: List<String>,
        count: Int,
        grade: String,
        wrongSummary: String
    ): String {
        val gradeLine = if (grade.isBlank()) "grade: unknown" else "grade: $grade"
        return """
            knowledgeTags: ${selectedTags.joinToString(", ")}
            count: $count
            $gradeLine
            wrongSummary:
            $wrongSummary

            Return JSON array only. No markdown or extra text.
            Every item must include: questionText, knowledgeTag, reason, answerText, priority.
        """.trimIndent()
    }

    private fun buildWrongSummary(wrongItems: List<WrongBookRow>): String {
        if (wrongItems.isEmpty()) return "none"
        return wrongItems
            .sortedByDescending { it.updatedAt }
            .take(5)
            .joinToString("\n") { row ->
                "- tag:${row.knowledgeTag}, errors:${row.errorCount}, question:${row.questionText.take(22)}"
            }
    }

    private fun parseAiJson(raw: String): JsonNode? {
        runCatching { objectMapper.readTree(raw) }.getOrNull()?.let { return it }

        val cleanedFence = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        runCatching { objectMapper.readTree(cleanedFence) }.getOrNull()?.let { return it }

        val arrStart = raw.indexOf('[')
        val arrEnd = raw.lastIndexOf(']')
        if (arrStart >= 0 && arrEnd > arrStart) {
            val maybeArray = raw.substring(arrStart, arrEnd + 1)
            return runCatching { objectMapper.readTree(maybeArray) }.getOrNull()
        }

        return null
    }

    private fun parseKnowledgeTags(raw: String): List<String> {
        return raw
            .split(Regex("[\u3001,\uFF0C;\uFF1B\\s]+"))
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
    }

    private fun normalizeTag(
        rawTag: String,
        selectedTags: List<String>,
        selectedSet: Set<String>,
        index: Int
    ): String {
        if (rawTag in selectedSet) return rawTag
        selectedTags.firstOrNull { rawTag.contains(it) }?.let { return it }
        return selectedTags[index % selectedTags.size]
    }

    private fun parsePriority(node: JsonNode, index: Int): Int {
        val parsed = when {
            node.isInt || node.isLong -> node.asInt()
            else -> node.asText("").trim().toIntOrNull()
        }
        return parsed?.coerceIn(1, 4) ?: defaultPriority(index)
    }

    private fun defaultPriority(index: Int): Int {
        return when (index) {
            0 -> 4
            1, 2 -> 3
            3, 4 -> 2
            else -> 1
        }
    }

    private fun normalizeAnswerText(
        rawAnswer: String,
        knowledgeTag: String,
        wrongItems: List<WrongBookRow>
    ): String {
        val answer = rawAnswer.trim()
        if (answer.isNotBlank()) {
            return answer.take(MAX_ANSWER_TEXT_LEN)
        }

        val matchedAnswer = wrongItems.asSequence()
            .filter { row -> parseKnowledgeTags(row.knowledgeTag).contains(knowledgeTag) }
            .map { it.correctAnswer.trim() }
            .firstOrNull { it.isNotBlank() }
        if (!matchedAnswer.isNullOrBlank()) {
            return matchedAnswer.take(MAX_ANSWER_TEXT_LEN)
        }

        return "\u53c2\u8003\u7b54\u6848\uff1a\u56f4\u7ed5$knowledgeTag\uff0c\u5148\u68b3\u7406\u9898\u610f\u548c\u5df2\u77e5\u6761\u4ef6\uff0c\u518d\u5206\u6b65\u5217\u5f0f\u8ba1\u7b97\uff0c\u6700\u540e\u5199\u51fa\u7ed3\u8bba\u5e76\u68c0\u67e5\u3002"
            .take(MAX_ANSWER_TEXT_LEN)
    }

    private fun toResponse(row: RecommendationRow): RecommendationResponse {
        return RecommendationResponse(
            id = row.id,
            questionText = row.questionText,
            knowledgeTag = row.knowledgeTag,
            reason = row.reason,
            answerText = row.answerText,
            priority = row.priority.coerceIn(1, 4),
            createdAt = UtcDateTimeFormatter.format(row.createdAt)
        )
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000

    companion object {
        private const val MAX_HISTORY_ROWS = 50
        private const val MAX_QUESTION_TEXT_LEN = 500
        private const val MAX_ANSWER_TEXT_LEN = 1_500
        private const val DEFAULT_TAG = "\u7efc\u5408"

        private const val AI_SYSTEM_PROMPT = """
            你是 K12 学习助教。
            根据给定的知识点标签生成练习题。
            只输出 JSON 数组，不要输出 markdown。
            每个元素必须包含：
            - questionText（题目文本）
            - knowledgeTag（知识点标签，必须来自给定标签）
            - reason（做题理由，不超过 40 个字符）
            - answerText（答案文本，不能为空）
            - priority（优先级 1..4）
        """
    }
}
