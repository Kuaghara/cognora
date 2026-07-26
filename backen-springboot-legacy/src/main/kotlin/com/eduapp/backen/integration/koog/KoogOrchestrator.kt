package com.eduapp.backen.integration.koog

import com.eduapp.backen.domain.model.ErrorType
import com.eduapp.backen.domain.model.LlmEnhancement
import com.eduapp.backen.exception.ExternalServiceException
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

data class PhotoDirectJudgeResult(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: String,
    val standardAnswer: String,
    val explanation: String,
    val knowledgeTags: List<String>,
    val confidence: Int
)

@Component
class KoogOrchestrator(
    private val koogChatClient: KoogChatClient,
    private val objectMapper: ObjectMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun isTemporarilyUnavailable(): Boolean = koogChatClient.isTemporarilyUnavailableNow()

    fun judgePhotoDirect(question: String, studentAnswer: String): PhotoDirectJudgeResult? {
        return runCatching {
            val systemPrompt = "你是中小学题目判题助教，只输出 JSON。"
            val userPrompt = """
                题目：$question
                学生答案：$studentAnswer

                请先自己推导标准答案，再完成判题。
                只返回 JSON，结构如下：
                {
                  "isCorrect": true/false,
                  "score": 0-100,
                  "errorType": "CORRECT|CALCULATION|MISSING_KEYWORDS|LOW_SIMILARITY|FORMAT_ERROR",
                  "standardAnswer": "最终标准答案",
                  "explanation": "给中小学生的解析，80-180字",
                  "knowledgeTags": ["标签1", "标签2"],
                  "confidence": 0-100
                }
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val parsed = parsePhotoJudgePayload(raw) ?: return null
            normalizePhotoDirectJudge(parsed)
        }.onFailure {
            logKoogFailure("Koog 直接判题失败", it)
        }.getOrNull()
    }

    fun judgePhotoWithStandard(
        question: String,
        standardAnswer: String,
        studentAnswer: String
    ): PhotoDirectJudgeResult? {
        return runCatching {
            val systemPrompt = "你是中小学题目判题助教，只输出 JSON。"
            val userPrompt = """
                题目：$question
                标准答案：$standardAnswer
                学生答案：$studentAnswer

                你必须以给定标准答案为准进行判题。
                只返回 JSON，结构如下：
                {
                  "isCorrect": true/false,
                  "score": 0-100,
                  "errorType": "CORRECT|CALCULATION|MISSING_KEYWORDS|LOW_SIMILARITY|FORMAT_ERROR",
                  "standardAnswer": "与输入一致或等价的标准答案",
                  "explanation": "给中小学生的解析，80-180字",
                  "knowledgeTags": ["标签1", "标签2"],
                  "confidence": 0-100
                }
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val parsed = parsePhotoJudgePayload(raw) ?: return null
            normalizePhotoDirectJudge(parsed).copy(
                standardAnswer = normalizeFinalAnswer(standardAnswer)
            )
        }.onFailure {
            logKoogFailure("Koog 标准答案判题失败", it)
        }.getOrNull()
    }

    fun verifyPhotoDirect(
        question: String,
        studentAnswer: String,
        draft: PhotoDirectJudgeResult
    ): PhotoDirectJudgeResult? {
        return runCatching {
            val systemPrompt = "你是中小学题目判题复核器，只输出 JSON。"
            val userPrompt = """
                题目：$question
                学生答案：$studentAnswer
                初判结果：
                {
                  "isCorrect": ${draft.isCorrect},
                  "score": ${draft.score},
                  "errorType": "${draft.errorType}",
                  "standardAnswer": "${draft.standardAnswer}",
                  "explanation": "${draft.explanation}",
                  "knowledgeTags": ${draft.knowledgeTags},
                  "confidence": ${draft.confidence}
                }

                任务：
                1. 检查初判是否合理；
                2. 若有问题请修正；若无问题可原样返回；
                3. 只返回 JSON，字段与初判一致。
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val parsed = parsePhotoJudgePayload(raw) ?: return null
            normalizePhotoDirectJudge(parsed)
        }.onFailure {
            logKoogFailure("Koog 复核判题失败", it)
        }.getOrNull()
    }

    fun enhancePhoto(
        question: String,
        standardAnswer: String,
        studentAnswer: String,
        ruleExplanation: String
    ): LlmEnhancement? {
        return runCatching {
            val systemPrompt = "你是教育助教，只输出 JSON。"
            val userPrompt = """
                题目：$question
                标准答案：$standardAnswer
                学生答案：$studentAnswer
                规则层结论：$ruleExplanation

                返回 JSON：
                {
                  "explanation": "给中小学生的简洁解析，80字以内",
                  "knowledgeTags": ["标签1", "标签2"]
                }
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val node = objectMapper.readTree(raw)
            val explanation = readText(node, "explanation", "解析").trim()
            val tags = readStringList(node, "knowledgeTags", "知识点标签")
            LlmEnhancement(
                explanation = explanation,
                knowledgeTags = tags.ifEmpty { listOf("易错复盘") },
                suggestion = null
            )
        }.onFailure {
            logKoogFailure("Koog 拍题增强失败", it)
        }.getOrNull()
    }

    fun enhanceRecite(standardText: String, asrText: String, missingWords: List<String>): LlmEnhancement? {
        return runCatching {
            val systemPrompt = "你是语文背诵老师，只输出 JSON。"
            val userPrompt = """
                原文：$standardText
                语音转写：$asrText
                漏词：${missingWords.joinToString("、")}

                返回 JSON：
                {
                  "suggestion": "给出1句改进建议，60字以内"
                }
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val node = objectMapper.readTree(raw)
            val suggestion = readText(node, "suggestion", "建议").trim()
            LlmEnhancement(
                explanation = "",
                knowledgeTags = emptyList(),
                suggestion = suggestion
            )
        }.onFailure {
            logKoogFailure("Koog 背诵增强失败", it)
        }.getOrNull()
    }

    fun solvePhotoStandardAnswer(question: String): Pair<String, String>? {
        return runCatching {
            val systemPrompt = "你是中小学题目解题助手，只输出 JSON。"
            val userPrompt = """
                题目：$question

                返回 JSON：
                {
                  "standardAnswer": "只保留最终答案，不要步骤，不要解释，不要换行",
                  "solution": "简要解题过程，120字以内"
                }
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val node = objectMapper.readTree(raw)
            val standardAnswer = normalizeFinalAnswer(readText(node, "standardAnswer", "标准答案"))
            val solution = readText(node, "solution", "解题过程").trim()
            standardAnswer to solution
        }.onFailure {
            logKoogFailure("Koog 求标准答案失败", it)
        }.getOrNull()
    }

    private fun logKoogFailure(message: String, error: Throwable) {
        if (error is ExternalServiceException) {
            log.warn("{}: {}", message, error.message)
        } else {
            log.warn(message, error)
        }
    }

    private fun parsePhotoJudgePayload(raw: String): PhotoDirectJudgePayload? {
        return runCatching {
            val node = objectMapper.readTree(raw)
            PhotoDirectJudgePayload(
                isCorrect = readBoolean(node, false, "isCorrect", "是否正确"),
                score = readInt(node, 0, "score", "分数"),
                errorType = readText(node, "errorType", "错误类型"),
                standardAnswer = readText(node, "standardAnswer", "标准答案"),
                explanation = readText(node, "explanation", "解析", "reason"),
                knowledgeTags = readStringList(node, "knowledgeTags", "知识点标签"),
                confidence = readInt(node, 60, "confidence", "置信度")
            )
        }.getOrNull()
    }

    private fun normalizePhotoDirectJudge(raw: PhotoDirectJudgePayload): PhotoDirectJudgeResult {
        val normalizedType = normalizeErrorType(raw.errorType, raw.isCorrect)
        val normalizedAnswer = normalizeFinalAnswer(raw.standardAnswer)
        val normalizedTags = raw.knowledgeTags.filter { it.isNotBlank() }.distinct().ifEmpty { listOf("综合") }
        val normalizedScore = raw.score.coerceIn(0, 100)
        val correctedScore = if (normalizedType == ErrorType.CORRECT.name) {
            normalizedScore.coerceAtLeast(90)
        } else {
            normalizedScore.coerceAtMost(99)
        }

        return PhotoDirectJudgeResult(
            isCorrect = normalizedType == ErrorType.CORRECT.name,
            score = correctedScore,
            errorType = normalizedType,
            standardAnswer = normalizedAnswer,
            explanation = raw.explanation.trim(),
            knowledgeTags = normalizedTags,
            confidence = raw.confidence.coerceIn(0, 100)
        )
    }

    private fun normalizeErrorType(raw: String, isCorrect: Boolean): String {
        if (isCorrect) return ErrorType.CORRECT.name
        return runCatching { ErrorType.valueOf(raw.trim().uppercase()) }
            .map { it.name }
            .getOrElse { ErrorType.FORMAT_ERROR.name }
    }

    private fun normalizeFinalAnswer(raw: String): String {
        return raw
            .replace("答案：", "")
            .replace("答案:", "")
            .replace("最终答案：", "")
            .replace("最终答案:", "")
            .trim()
            .lineSequence()
            .firstOrNull()
            .orEmpty()
            .trim()
    }

    private fun readText(node: JsonNode, vararg keys: String): String {
        keys.forEach { key ->
            val value = node.path(key).asText("").trim()
            if (value.isNotBlank()) return value
        }
        return ""
    }

    private fun readInt(node: JsonNode, default: Int, vararg keys: String): Int {
        keys.forEach { key ->
            val target = node.path(key)
            if (target.isInt || target.isLong) return target.asInt(default)
            val text = target.asText("").trim()
            if (text.isNotBlank()) {
                text.toIntOrNull()?.let { return it }
            }
        }
        return default
    }

    private fun readBoolean(node: JsonNode, default: Boolean, vararg keys: String): Boolean {
        keys.forEach { key ->
            val target = node.path(key)
            if (target.isBoolean) return target.asBoolean(default)
            val text = target.asText("").trim().lowercase()
            if (text in listOf("true", "1", "是", "正确")) return true
            if (text in listOf("false", "0", "否", "错误")) return false
        }
        return default
    }

    private fun readStringList(node: JsonNode, vararg keys: String): List<String> {
        keys.forEach { key ->
            val target = node.path(key)
            if (target.isArray) {
                val values = target.map { it.asText("").trim() }.filter { it.isNotBlank() }
                if (values.isNotEmpty()) return values
            }
            val text = target.asText("").trim()
            if (text.isNotBlank()) {
                val values = text
                    .split('、', ',', ';', '；', '|')
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                if (values.isNotEmpty()) return values
            }
        }
        return emptyList()
    }

    private data class PhotoDirectJudgePayload(
        val isCorrect: Boolean,
        val score: Int,
        val errorType: String,
        val standardAnswer: String,
        val explanation: String,
        val knowledgeTags: List<String>,
        val confidence: Int
    )
}
