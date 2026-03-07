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
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRow
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class RecommendationService(
    private val userRepository: UserRepository,
    private val wrongBookRepository: WrongBookRepository,
    private val recommendationRepository: RecommendationRepository,
    private val deepSeekClient: DeepSeekClient,
    private val deepSeekProperties: DeepSeekProperties,
    private val objectMapper: ObjectMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun refreshRecommendations(userId: Long): List<RecommendationDraft> {
        // 旧链路兼容：当业务侧触发刷新时，仍生成一批基础推荐并入库。
        userRepository.ensureUser(userId)
        val wrongItems = wrongBookRepository.findByUser(userId)
        val fallback = buildFallbackDrafts(
            userId = userId,
            selectedTags = wrongItems.flatMap { parseKnowledgeTags(it.knowledgeTag) }.ifEmpty { listOf(DEFAULT_TAG) },
            count = 3,
            wrongItems = wrongItems
        )
        recommendationRepository.insertBatchForUser(userId, fallback)
        recommendationRepository.trimOverflow(userId, MAX_HISTORY_ROWS)
        return fallback
    }

    fun generateByTags(userId: Long, knowledgeTags: List<String>, count: Int): List<RecommendationResponse> {
        val startNs = System.nanoTime()
        userRepository.ensureUser(userId)

        val selectedTags = knowledgeTags
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
        if (selectedTags.isEmpty()) {
            throw BadRequestException("knowledgeTags \u4e0d\u80fd\u4e3a\u7a7a")
        }

        val safeCount = count.coerceIn(1, 10)
        val wrongItems = wrongBookRepository.findByUser(userId)
        val (drafts, source) = generateAiFirstDrafts(
            userId = userId,
            selectedTags = selectedTags,
            count = safeCount,
            wrongItems = wrongItems
        )

        val savedRows = recommendationRepository.insertBatchForUser(userId, drafts)
        recommendationRepository.trimOverflow(userId, MAX_HISTORY_ROWS)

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

    fun deleteRecommendation(userId: Long, recommendationId: Long): Boolean {
        userRepository.ensureUser(userId)
        val deleted = recommendationRepository.deleteByIdAndUser(recommendationId, userId)
        if (!deleted) {
            throw ResourceNotFoundException("\u63a8\u8350\u9898\u4e0d\u5b58\u5728\u6216\u65e0\u6743\u9650\u8bbf\u95ee")
        }
        return true
    }

    fun list(userId: Long): List<RecommendationResponse> {
        userRepository.ensureUser(userId)
        return recommendationRepository.findByUser(userId).map(::toResponse)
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
            count = count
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
        count: Int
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
            val priority = parsePriority(node.path("priority"), index)

            drafts += RecommendationDraft(
                userId = userId,
                questionText = questionText.take(MAX_QUESTION_TEXT_LEN),
                knowledgeTag = knowledgeTag,
                reason = reason,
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
            .mapValues { (_, rows) -> rows.maxByOrNull { it.errorCount }?.questionText?.take(26).orEmpty() }

        return (0 until count).map { index ->
            val tag = selectedTags[index % selectedTags.size]
            val sample = sampleByTag[tag].orEmpty()
            val questionText = if (sample.isNotBlank()) {
                "\u3010$tag\u3011\u5de9\u56fa\u7ec3\u4e60\uff1a\u56f4\u7ed5\u201c$sample\u201d\u8bbe\u8ba1\u4e00\u9898\u5e76\u5b8c\u6210\u6c42\u89e3\u3002"
            } else {
                "\u3010$tag\u3011\u5de9\u56fa\u7ec3\u4e60\uff1a\u8bf7\u5b8c\u6210\u4e00\u9053\u57fa\u7840\u5230\u8fdb\u9636\u7684\u5206\u5c42\u7ec3\u4e60\u3002"
            }
            RecommendationDraft(
                userId = userId,
                questionText = questionText.take(MAX_QUESTION_TEXT_LEN),
                knowledgeTag = tag,
                reason = "AI\u6682\u4e0d\u53ef\u7528\uff0c\u5148\u8fdb\u884c$tag\u5b9a\u5411\u5de9\u56fa\u3002",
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
        val gradeLine = if (grade.isBlank()) "\u5e74\u7ea7\uff1a\u672a\u63d0\u4f9b" else "\u5e74\u7ea7\uff1a$grade"
        return """
            输入知识点：${selectedTags.joinToString("、")}
            题目数量：$count
            $gradeLine
            最近错题摘要：
            $wrongSummary

            请仅输出 JSON 数组，不要输出 Markdown。
        """.trimIndent()
    }

    private fun buildWrongSummary(wrongItems: List<WrongBookRow>): String {
        if (wrongItems.isEmpty()) return "\u65e0\u6700\u8fd1\u9519\u9898\u8bb0\u5f55"
        return wrongItems
            .sortedByDescending { it.updatedAt }
            .take(5)
            .joinToString("\n") { row ->
                "- \u77e5\u8bc6\u70b9:${row.knowledgeTag} \u9519\u8bef\u6b21\u6570:${row.errorCount} \u9898\u5e72:${row.questionText.take(22)}"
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

    private fun toResponse(row: RecommendationRow): RecommendationResponse {
        return RecommendationResponse(
            id = row.id,
            questionText = row.questionText,
            knowledgeTag = row.knowledgeTag,
            reason = row.reason,
            priority = row.priority.coerceIn(1, 4),
            createdAt = UtcDateTimeFormatter.format(row.createdAt)
        )
    }

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000

    companion object {
        private const val MAX_HISTORY_ROWS = 50
        private const val MAX_QUESTION_TEXT_LEN = 500
        private const val DEFAULT_TAG = "\u7efc\u5408"
        private const val AI_SYSTEM_PROMPT = """
            你是中小学学习助手，请根据给定知识点生成练习题。
            仅输出 JSON 数组，不要输出 Markdown。
            每个元素包含字段：
            - questionText（题干）
            - knowledgeTag（必须来自输入知识点之一）
            - reason（推荐原因，<=40字）
            - priority（1~4，4最高）
            不要输出答案。
        """
    }
}
