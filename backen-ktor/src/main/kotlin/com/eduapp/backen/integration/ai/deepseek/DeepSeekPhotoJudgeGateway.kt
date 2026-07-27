package com.eduapp.backen.integration.ai.deepseek

import com.eduapp.backen.config.DeepSeekConfig
import com.eduapp.backen.domain.model.PhotoJudgeResult
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.PhotoJudgeGateway
import com.eduapp.backen.integration.ai.StreamingCompletionPort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory

/**
 * DeepSeek 拍照判题网关：通过 AI 完成判题、复核、解题与增强的全流程实现。
 *
 * ## 职责
 * - 依据标准答案判题或 AI 自行推导标准答案后判题
 * - 对初判结果做二次复核
 * - 仅解题，返回标准答案与简要过程
 * - 对规则层结论做 AI 增强（生成讲解与知识点标签）
 * - JSON 响应解析、字段归一化、答案格式清理
 */
class DeepSeekPhotoJudgeGateway(
    private val json: JsonCompletionPort,
    private val stream: StreamingCompletionPort,
    private val config: DeepSeekConfig
) : PhotoJudgeGateway {

    private val log = LoggerFactory.getLogger(DeepSeekPhotoJudgeGateway::class.java)

    // ── Public interface ──────────────────────────────────────────────────

    /** AI 是否处于临时不可用（未配置密钥或熔断打开）。 */
    override fun isTemporarilyUnavailable(): Boolean = !config.enabled

    /** 依据给定标准答案判题，返回判题结果或 null。 */
    override fun judgeWithStandard(
        question: String,
        standardAnswer: String,
        studentAnswer: String
    ): PhotoJudgeResult? {
        if (!config.enabled) return null
        val sys = "你是中小学题目判题助教，只输出 JSON。"
        val usr = """
题目：$question
标准答案：$standardAnswer
学生答案：$studentAnswer

你必须以给定标准答案为准进行判题。
只返回 JSON，结构如下：
{"isCorrect": true/false, "score": 0-100, "errorType": "CORRECT|CALCULATION|MISSING_KEYWORDS|LOW_SIMILARITY|FORMAT_ERROR", "standardAnswer": "与输入一致或等价的标准答案", "explanation": "给中小学生的解析，80-180字", "knowledgeTags": ["标签1","标签2"], "confidence": 0-100}
        """.trimIndent()
        val content = call(sys, usr) ?: return null
        val result = parsePhotoJudge(content) ?: return null
        return result.copy(standardAnswer = normalizeFinalAnswer(standardAnswer))
    }

    /** 未给标准答案时，AI 自行推导并判题，返回判题结果或 null。 */
    override fun judgeDirect(question: String, studentAnswer: String): PhotoJudgeResult? {
        if (!config.enabled) return null
        val sys = "你是中小学题目判题助教，只输出 JSON。"
        val usr = """
题目：$question
学生答案：$studentAnswer

请先自己推导标准答案，再完成判题。
只返回 JSON，结构如下：
{"isCorrect": true/false, "score": 0-100, "errorType": "CORRECT|CALCULATION|MISSING_KEYWORDS|LOW_SIMILARITY|FORMAT_ERROR", "standardAnswer": "最终标准答案", "explanation": "给中小学生的解析，80-180字", "knowledgeTags": ["标签1","标签2"], "confidence": 0-100}
        """.trimIndent()
        val content = call(sys, usr) ?: return null
        return parsePhotoJudge(content)
    }

    /** 对初判结果做二次复核，返回修正后的判题结果或 null。 */
    override fun verifyDirect(
        question: String,
        studentAnswer: String,
        prior: PhotoJudgeResult
    ): PhotoJudgeResult? {
        if (!config.enabled) return null
        val tagsJson = prior.knowledgeTags.joinToString(", ") { "\"$it\"" }
        val sys = "你是中小学题目判题复核器，只输出 JSON。"
        val usr = """
题目：$question
学生答案：$studentAnswer
初判结果：
{"isCorrect": ${prior.isCorrect}, "score": ${prior.score}, "errorType": "${prior.errorType}", "standardAnswer": "${prior.standardAnswer}", "explanation": "${prior.explanation}", "knowledgeTags": [$tagsJson], "confidence": ${prior.confidence}}

任务：
1. 检查初判是否合理；
2. 若有问题请修正；若无问题可原样返回；
3. 只返回 JSON，字段与初判一致。
        """.trimIndent()
        val content = call(sys, usr) ?: return null
        return parsePhotoJudge(content)
    }

    /** 仅解题，返回（标准答案, 简要过程），失败返回 null。 */
    override fun solveStandardAnswer(question: String): Pair<String, String>? {
        if (!config.enabled) return null
        val sys = "你是中小学题目解题助手，只输出 JSON。"
        val usr = """
题目：$question

返回 JSON：
{"standardAnswer": "只保留最终答案，不要步骤，不要解释，不要换行", "solution": "简要解题过程，120字以内"}
        """.trimIndent()
        val content = call(sys, usr) ?: return null
        val normalized = normalizeJson(content) ?: run {
            log.warn("[PhotoJudge] solveStandardAnswer: normalizeJson failed, raw={}", content.take(200))
            return null
        }
        return try {
            val obj = Json.parseToJsonElement(normalized).jsonObject
            val answer = readText(obj, "standardAnswer", "standard_answer", "答案")
            if (answer.isNullOrBlank()) {
                log.warn("[PhotoJudge] solveStandardAnswer: empty standardAnswer in response")
                null
            } else {
                val solution = readText(obj, "solution", "解题过程", "process") ?: ""
                Pair(normalizeFinalAnswer(answer), solution)
            }
        } catch (e: Exception) {
            log.warn("[PhotoJudge] solveStandardAnswer: parse error - {}", e.message)
            null
        }
    }

    /** 在规则层结论基础上做 AI 增强，返回（讲解, 知识点标签列表），失败返回 null。 */
    override fun enhancePhoto(
        question: String,
        standardAnswer: String,
        studentAnswer: String,
        ruleExplanation: String
    ): Pair<String, List<String>>? {
        if (!config.enabled) return null
        val sys = "你是教育助教，只输出 JSON。"
        val usr = """
题目：$question
标准答案：$standardAnswer
学生答案：$studentAnswer
规则层结论：$ruleExplanation

返回 JSON：
{"explanation": "给中小学生的简洁解析，80字以内", "knowledgeTags": ["标签1","标签2"]}
        """.trimIndent()
        val content = call(sys, usr) ?: return null
        val normalized = normalizeJson(content) ?: run {
            log.warn("[PhotoJudge] enhancePhoto: normalizeJson failed, raw={}", content.take(200))
            return null
        }
        return try {
            val obj = Json.parseToJsonElement(normalized).jsonObject
            val explanation = readText(obj, "explanation", "解析") ?: run {
                log.warn("[PhotoJudge] enhancePhoto: missing explanation")
                return null
            }
            val tags = readStringList(obj, "knowledgeTags", "知识点标签", "tags")
            Pair(explanation, tags)
        } catch (e: Exception) {
            log.warn("[PhotoJudge] enhancePhoto: parse error - {}", e.message)
            null
        }
    }

    // ── Private: AI call ──────────────────────────────────────────────────

    private fun call(systemPrompt: String, userPrompt: String): String? {
        val messages = listOf(
            DeepSeekMessage("system", systemPrompt),
            DeepSeekMessage("user", userPrompt)
        )
        val result = json.chatJsonWithMeta(messages, config.judgeModel, config.requestTimeoutMillis)
        if (!result.isSuccess || result.content == null) {
            log.warn(
                "[PhotoJudge] AI call failed: errorType={} msg={}",
                result.errorType, result.errorMessage
            )
            return null
        }
        return result.content
    }

    // ── Private: JSON normalisation ───────────────────────────────────────

    /** 去掉 markdown 围栏，提取第一个完整 {...}；解析失败返回 null。 */
    private fun normalizeJson(raw: String): String? {
        val stripped = raw
            .replace(Regex("```json\\s*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("```\\s*"), "")
            .trim()
        val start = stripped.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var end = -1
        for (i in start until stripped.length) {
            when (stripped[i]) {
                '{' -> depth++
                '}' -> {
                    depth--
                    if (depth == 0) {
                        end = i
                        break
                    }
                }
            }
        }
        if (end < 0) return null
        val candidate = stripped.substring(start, end + 1)
        return try {
            Json.parseToJsonElement(candidate)
            candidate
        } catch (_: Exception) {
            null
        }
    }

    // ── Private: multi-key readers ────────────────────────────────────────

    private fun readText(obj: JsonObject, vararg keys: String): String? {
        for (key in keys) {
            val v = obj[key] ?: continue
            val s = try {
                v.jsonPrimitive.content
            } catch (_: Exception) {
                continue
            }
            if (s.isNotBlank()) return s
        }
        return null
    }

    @Suppress("SameParameterValue")
    private fun readBool(obj: JsonObject, default: Boolean, vararg keys: String): Boolean {
        for (key in keys) {
            val v = obj[key] ?: continue
            val s = try {
                v.jsonPrimitive.content
            } catch (_: Exception) {
                continue
            }
            return when (s.trim().lowercase()) {
                "true", "1", "是" -> true
                "false", "0", "否" -> false
                else -> continue
            }
        }
        return default
    }

    private fun readInt(obj: JsonObject, default: Int, vararg keys: String): Int {
        for (key in keys) {
            val v = obj[key] ?: continue
            val n = try {
                v.jsonPrimitive.content.trim().toInt()
            } catch (_: Exception) {
                continue
            }
            return n
        }
        return default
    }

    private fun readStringList(obj: JsonObject, vararg keys: String): List<String> {
        for (key in keys) {
            val v = obj[key] ?: continue
            // 优先尝试 JSON 数组
            val arr = try {
                v.jsonArray
            } catch (_: Exception) {
                null
            }
            if (arr != null) {
                val list = arr.mapNotNull {
                    try {
                        it.jsonPrimitive.content.takeIf { s -> s.isNotBlank() }
                    } catch (_: Exception) {
                        null
                    }
                }
                if (list.isNotEmpty()) return list
            }
            // 回退：分隔符字符串
            val s = try {
                v.jsonPrimitive.content
            } catch (_: Exception) {
                continue
            }
            if (s.isNotBlank()) {
                val parts = s.split(Regex("[、,;；|]")).map { it.trim() }.filter { it.isNotBlank() }
                if (parts.isNotEmpty()) return parts
            }
        }
        return emptyList()
    }

    // ── Private: parsing & normalisation ─────────────────────────────────

    private fun parsePhotoJudge(content: String): PhotoJudgeResult? {
        val normalized = normalizeJson(content) ?: run {
            log.warn("[PhotoJudge] parsePhotoJudge: normalizeJson failed, raw={}", content.take(200))
            return null
        }
        return try {
            val obj = Json.parseToJsonElement(normalized).jsonObject
            val isCorrectRaw = readBool(obj, false, "isCorrect", "是否正确")
            val score = readInt(obj, 0, "score")
            val errorType = readText(obj, "errorType") ?: if (isCorrectRaw) "CORRECT" else "LOW_SIMILARITY"
            val standardAnswer = readText(obj, "standardAnswer") ?: ""
            val explanation = readText(obj, "explanation", "reason") ?: ""
            val knowledgeTags = readStringList(obj, "knowledgeTags", "知识点标签")
            val confidence = readInt(obj, 60, "confidence", "置信度")
            normalizePhotoDirectJudge(
                PhotoJudgeResult(
                    isCorrect = isCorrectRaw,
                    score = score,
                    errorType = errorType,
                    standardAnswer = standardAnswer,
                    explanation = explanation,
                    knowledgeTags = knowledgeTags,
                    confidence = confidence
                )
            )
        } catch (e: Exception) {
            log.warn("[PhotoJudge] parsePhotoJudge: parse error - {}", e.message)
            null
        }
    }

    /** errorType 规范化、isCorrect 与 errorType 对齐、score 约束、knowledgeTags 去重去空兜底。 */
    private fun normalizePhotoDirectJudge(r: PhotoJudgeResult): PhotoJudgeResult {
        val et = r.errorType.uppercase()
        val isCorrect = et == "CORRECT"
        val score = when {
            isCorrect -> r.score.coerceAtLeast(90).coerceIn(0, 100)
            else -> r.score.coerceAtMost(99).coerceIn(0, 100)
        }
        val tags = r.knowledgeTags
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .ifEmpty { listOf("综合") }
        return r.copy(
            isCorrect = isCorrect,
            errorType = et,
            score = score,
            knowledgeTags = tags
        )
    }

    /** 去掉「答案：/答案:/Answer:」等前缀，取第一行 trim。 */
    private fun normalizeFinalAnswer(s: String): String {
        val prefixes = listOf("答案：", "答案:", "Answer:", "answer:")
        var result = s.trim()
        for (prefix in prefixes) {
            if (result.startsWith(prefix)) {
                result = result.removePrefix(prefix).trim()
                break
            }
        }
        return result.lines().firstOrNull { it.isNotBlank() }?.trim() ?: result.trim()
    }

    /**
     * 真流式判题：通过 DeepSeek 原生 token 级流式输出，实时回调每个增量文本。
     *
     * @param systemPrompt 系统提示词
     * @param userPrompt 用户提示词
     * @param onDelta 每收到一个 token 时回调增量文本，可用于 SSE 下发
     * @param isCancelled 客户端取消检测
     * @return 累积的完整 JSON 响应文本；流式失败返回 null，由上层回退到阻塞式判题
     */
    fun streamJudge(
        systemPrompt: String,
        userPrompt: String,
        onDelta: (String) -> Unit,
        isCancelled: () -> Boolean = { false }
    ): String? {
        if (!config.enabled) return null
        val messages = listOf(
            DeepSeekMessage("system", systemPrompt),
            DeepSeekMessage("user", userPrompt)
        )
        val result = stream.streamText(
            model = config.judgeModel,
            messages = messages,
            onChunk = { chunk -> chunk.content?.let { onDelta(it) } },
            isCancelled = isCancelled,
            thinkingEnabled = config.streamThinkingEnabled,
            includeReasoning = false
        )
        return if (result.content.isNullOrBlank()) null else result.content
    }

    /**
     * 真流式判题（带标准答案）。调用 streamJudge，失败后自动退化到阻塞式。
     *
     * @param onDelta 实时文本增量回调
     * @return 解析后的 [PhotoJudgeResult]；失败返回 null
     */
    fun streamJudgedWithStandard(
        question: String, standardAnswer: String, studentAnswer: String,
        onDelta: (String) -> Unit, isCancelled: () -> Boolean = { false }
    ): PhotoJudgeResult? {
        if (!config.enabled) return null
        val sys = "你是中小学题目判题助教，只输出 JSON。"
        val usr = """
题目：$question
标准答案：$standardAnswer
学生答案：$studentAnswer

你必须以给定标准答案为准进行判题。
只返回 JSON，结构如下：
{"isCorrect": true/false, "score": 0-100, "errorType": "CORRECT|CALCULATION|MISSING_KEYWORDS|LOW_SIMILARITY|FORMAT_ERROR", "standardAnswer": "与输入一致或等价的标准答案", "explanation": "给中小学生的解析，80-180字", "knowledgeTags": ["标签1","标签2"], "confidence": 0-100}
        """.trimIndent()
        val raw = streamJudge(sys, usr, onDelta, isCancelled) ?: return null
        return parsePhotoJudge(raw)?.copy(standardAnswer = normalizeFinalAnswer(standardAnswer))
    }

    /**
     * 真流式判题（无标准答案）。AI 自行推导标准答案并判题。
     */
    fun streamJudgedDirect(
        question: String, studentAnswer: String,
        onDelta: (String) -> Unit, isCancelled: () -> Boolean = { false }
    ): PhotoJudgeResult? {
        if (!config.enabled) return null
        val sys = "你是中小学题目判题助教，只输出 JSON。"
        val usr = """
题目：$question
学生答案：$studentAnswer

请先自己推导标准答案，再完成判题。
只返回 JSON，结构如下：
{"isCorrect": true/false, "score": 0-100, "errorType": "CORRECT|CALCULATION|MISSING_KEYWORDS|LOW_SIMILARITY|FORMAT_ERROR", "standardAnswer": "最终标准答案", "explanation": "给中小学生的解析，80-180字", "knowledgeTags": ["标签1","标签2"], "confidence": 0-100}
        """.trimIndent()
        val raw = streamJudge(sys, usr, onDelta, isCancelled) ?: return null
        return parsePhotoJudge(raw)
    }
}
