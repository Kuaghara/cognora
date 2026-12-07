package org.example.front.core.edge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.example.front.model.RecommendationItem
import org.example.front.model.WeeklyReport
import org.example.front.platform.AppSettingsStore
import kotlin.math.roundToInt
import kotlin.time.Clock

sealed interface EdgeTextOutcome {
    data class Success(val text: String) : EdgeTextOutcome
    data class Unavailable(val reason: String) : EdgeTextOutcome
}

sealed interface EdgeRecommendationsOutcome {
    data class Success(val items: List<RecommendationItem>) : EdgeRecommendationsOutcome
    data class Unavailable(val reason: String) : EdgeRecommendationsOutcome
}

/**
 * Shared opt-in on-device MiniCPM-V fallback gateway for secondary AI features
 * (quick reader, read-only assistant Q&A, weekly report interpretation, and
 * wrong-book recommendation generation).
 */
interface EdgeTextFallback {
    fun isEnabled(): Boolean

    suspend fun answerQuickReader(
        materialTitle: String,
        selectedText: String,
        action: String,
        question: String
    ): EdgeTextOutcome

    suspend fun answerAssistantOffline(
        question: String,
        recentHistory: List<Pair<String, String>> = emptyList()
    ): EdgeTextOutcome

    suspend fun interpretWeeklyReport(report: WeeklyReport): EdgeTextOutcome

    suspend fun generateRecommendations(
        knowledgeTags: List<String>,
        count: Int = 3
    ): EdgeRecommendationsOutcome
}

object UnavailableEdgeTextFallback : EdgeTextFallback {
    override fun isEnabled(): Boolean = false

    override suspend fun answerQuickReader(
        materialTitle: String,
        selectedText: String,
        action: String,
        question: String
    ): EdgeTextOutcome = EdgeTextOutcome.Unavailable("端侧模型回退未启用")

    override suspend fun answerAssistantOffline(
        question: String,
        recentHistory: List<Pair<String, String>>
    ): EdgeTextOutcome = EdgeTextOutcome.Unavailable("端侧模型回退未启用")

    override suspend fun interpretWeeklyReport(report: WeeklyReport): EdgeTextOutcome =
        EdgeTextOutcome.Unavailable("端侧模型回退未启用")

    override suspend fun generateRecommendations(
        knowledgeTags: List<String>,
        count: Int
    ): EdgeRecommendationsOutcome = EdgeRecommendationsOutcome.Unavailable("端侧模型回退未启用")
}

class ManagedEdgeTextFallback(
    private val manager: EdgeModelManager,
    private val isFallbackAllowed: () -> Boolean = { AppSettingsStore.load().enableLocalFallback },
    private val idSeedProvider: () -> Long = { Clock.System.now().toEpochMilliseconds() }
) : EdgeTextFallback {

    override fun isEnabled(): Boolean = isFallbackAllowed()

    override suspend fun answerQuickReader(
        materialTitle: String,
        selectedText: String,
        action: String,
        question: String
    ): EdgeTextOutcome {
        if (!isEnabled()) {
            return EdgeTextOutcome.Unavailable("已在设置中关闭端侧模型回退")
        }
        val prompt = buildQuickReaderEdgePrompt(
            materialTitle = materialTitle,
            selectedText = selectedText,
            action = action,
            question = question
        )
        return manager.generateText(prompt = prompt, maxTokens = 280, timeoutMs = 20_000L)
    }

    override suspend fun answerAssistantOffline(
        question: String,
        recentHistory: List<Pair<String, String>>
    ): EdgeTextOutcome {
        if (!isEnabled()) {
            return EdgeTextOutcome.Unavailable("已在设置中关闭端侧模型回退")
        }
        val prompt = buildAssistantOfflinePrompt(question = question, recentHistory = recentHistory)
        return manager.generateText(prompt = prompt, maxTokens = 320, timeoutMs = 22_000L)
    }

    override suspend fun interpretWeeklyReport(report: WeeklyReport): EdgeTextOutcome {
        if (!isEnabled()) {
            return EdgeTextOutcome.Unavailable("已在设置中关闭端侧模型回退")
        }
        val prompt = buildWeeklyReportEdgePrompt(report)
        return manager.generateText(prompt = prompt, maxTokens = 300, timeoutMs = 20_000L)
    }

    override suspend fun generateRecommendations(
        knowledgeTags: List<String>,
        count: Int
    ): EdgeRecommendationsOutcome {
        if (!isEnabled()) {
            return EdgeRecommendationsOutcome.Unavailable("已在设置中关闭端侧模型回退")
        }
        val normalizedTags = knowledgeTags.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (normalizedTags.isEmpty()) {
            return EdgeRecommendationsOutcome.Unavailable("未选择有效知识点")
        }
        val safeCount = count.coerceIn(1, 5)
        val prompt = buildRecommendationsEdgePrompt(normalizedTags, safeCount)
        return when (val outcome = manager.generateText(prompt = prompt, maxTokens = 380, timeoutMs = 25_000L)) {
            is EdgeTextOutcome.Unavailable -> EdgeRecommendationsOutcome.Unavailable(outcome.reason)
            is EdgeTextOutcome.Success -> {
                val parsed = parseEdgeRecommendations(
                    raw = outcome.text,
                    fallbackTags = normalizedTags,
                    maxCount = safeCount,
                    idSeed = idSeedProvider()
                )
                if (parsed.isEmpty()) {
                    EdgeRecommendationsOutcome.Unavailable("端侧模型未能生成有效推荐题格式")
                } else {
                    EdgeRecommendationsOutcome.Success(parsed)
                }
            }
        }
    }
}

internal fun buildQuickReaderEdgePrompt(
    materialTitle: String,
    selectedText: String,
    action: String,
    question: String
): String {
    val taskLabel = when (action.trim().uppercase()) {
        "EXPLAIN" -> "通俗讲解选段含义与核心概念"
        "SUMMARY" -> "用要点提炼选段核心内容"
        "TRANSLATE" -> "准确翻译并解释选段中的关键表达"
        "KEY_POINTS" -> "列出选段中的 3 条左右核心考点与记忆要点"
        else -> "结合选段直接回答学习者问题"
    }
    val clippedTitle = materialTitle.trim().take(80)
    val clippedSelection = selectedText.trim().take(480)
    val clippedQuestion = question.trim().take(200)
    return buildString {
        appendLine("你是学习伴读助教。请用简洁清晰的中文完成任务：$taskLabel。")
        if (clippedTitle.isNotBlank()) {
            appendLine("资料标题：$clippedTitle")
        }
        appendLine("选段原文：$clippedSelection")
        if (clippedQuestion.isNotBlank()) {
            appendLine("学习者提问：$clippedQuestion")
        }
        append("要求：只基于选段与基础学科知识作答，条理清晰，控制在 220 字以内。")
    }
}

internal fun buildAssistantOfflinePrompt(
    question: String,
    recentHistory: List<Pair<String, String>>
): String {
    val clippedQuestion = question.trim().take(360)
    val clippedHistory = recentHistory
        .takeLast(4)
        .filter { it.second.isNotBlank() }
    return buildString {
        appendLine("你是知间离线学习助教（端侧纯问答模式，不能修改云端计划或错题本）。")
        appendLine("请直接用清晰、简洁的中文回答学生的问题；如涉及修改云端数据，请提示联网后再同步。")
        if (clippedHistory.isNotEmpty()) {
            appendLine("近期对话：")
            clippedHistory.forEach { (role, content) ->
                appendLine("$role：${content.trim().take(160)}")
            }
        }
        append("学生问题：$clippedQuestion")
    }
}

internal fun buildWeeklyReportEdgePrompt(report: WeeklyReport): String {
    val accuracyPercent = if (report.totalProblems > 0) {
        ((report.correctProblems.toDouble() / report.totalProblems.toDouble()) * 100.0).roundToInt()
    } else {
        0
    }
    val recitePercent = (report.avgReciteAccuracy * if (report.avgReciteAccuracy <= 1.0) 100.0 else 1.0).roundToInt()
    val weakTags = report.knowledgeTags
        .sortedByDescending { it.wrongCount }
        .take(5)
        .joinToString("；") { "${it.knowledgeTag}(做题${it.problemCount},错题${it.wrongCount})" }
        .ifBlank { "暂无明显错题标签" }

    return """
        你是学习周报分析助教。请只依据以下本周学习统计数据，用中文输出 3 段简明解读：
        1. 本周总体表现
        2. 薄弱知识点诊断
        3. 下周可执行建议（2-3 条）
        统计周期：${report.weekStart} 至 ${report.weekEnd}
        总题数：${report.totalProblems}，做对：${report.correctProblems}，正确率：${accuracyPercent}%
        背诵次数：${report.totalRecites}，平均背诵准确度：${recitePercent}%
        知识点表现：$weakTags
    """.trimIndent()
}

internal fun buildRuleWeeklyReportInterpretation(report: WeeklyReport): String {
    val accuracyPercent = if (report.totalProblems > 0) {
        ((report.correctProblems.toDouble() / report.totalProblems.toDouble()) * 100.0).roundToInt()
    } else {
        0
    }
    val recitePercent = (report.avgReciteAccuracy * if (report.avgReciteAccuracy <= 1.0) 100.0 else 1.0).roundToInt()
    val weakTags = report.knowledgeTags
        .filter { it.wrongCount > 0 }
        .sortedByDescending { it.wrongCount }
        .take(3)

    return buildString {
        appendLine("【本周总体表现】")
        appendLine("周期 ${report.weekStart} 至 ${report.weekEnd}，共完成 ${report.totalProblems} 题（做对 ${report.correctProblems} 题，正确率 ${accuracyPercent}%），完成背诵 ${report.totalRecites} 次（平均准确度 ${recitePercent}%）。")
        appendLine()
        appendLine("【薄弱知识点】")
        if (weakTags.isEmpty()) {
            appendLine("本周暂无集中错题知识点，整体掌握较稳定。")
        } else {
            weakTags.forEach { tag ->
                appendLine("- ${tag.knowledgeTag}：共练习 ${tag.problemCount} 题，错题 ${tag.wrongCount} 道")
            }
        }
        appendLine()
        appendLine("【下周建议】")
        if (weakTags.isNotEmpty()) {
            val topTag = weakTags.first().knowledgeTag
            appendLine("1. 优先针对「$topTag」回顾错题本并完成 3 道同类变式题。")
        } else {
            appendLine("1. 保持当前节奏，适当增加中等难度综合题练习。")
        }
        if (report.totalRecites == 0 || recitePercent < 80) {
            append("2. 建议每天安排 1 次 10 分钟朗读背诵，稳步提升准确度。")
        } else {
            append("2. 背诵表现稳定，可结合阅读伴读巩固重点易混概念。")
        }
    }
}

internal fun buildRecommendationsEdgePrompt(
    knowledgeTags: List<String>,
    count: Int
): String {
    val tagsJoined = knowledgeTags.joinToString("、")
    return """
        你是学科出题助教。请针对知识点【$tagsJoined】出 $count 道练习题，仅输出合法 JSON 数组：
        [{"questionText":"完整题干","knowledgeTag":"所属知识点","reason":"推荐理由","answerText":"简明答案与思路","priority":2}]
        要求：题干清晰、答案简洁、priority 为 1 到 3 的整数。
    """.trimIndent()
}

private val EdgeFallbackJson = Json { ignoreUnknownKeys = true }

internal fun parseEdgeRecommendations(
    raw: String,
    fallbackTags: List<String>,
    maxCount: Int,
    idSeed: Long
): List<RecommendationItem> {
    val trimmed = raw.trim()
    if (trimmed.length < 6) return emptyList()
    val defaultTag = fallbackTags.firstOrNull()?.ifBlank { "综合巩固" } ?: "综合巩固"

    val jsonItems = extractJsonRecommendations(trimmed)
    if (jsonItems.isNotEmpty()) {
        return jsonItems.take(maxCount).mapIndexedNotNull { index, obj ->
            val question = obj.edgeString("questionText")
                .ifBlank { obj.edgeString("question") }
            if (question.isBlank()) return@mapIndexedNotNull null
            val tag = obj.edgeString("knowledgeTag").ifBlank {
                fallbackTags.getOrElse(index % fallbackTags.size) { defaultTag }
            }
            val rawReason = obj.edgeString("reason").ifBlank { "围绕「$tag」巩固薄弱点" }
            val reason = appendEdgeOfflineMarker(rawReason)
            val answer = obj.edgeString("answerText")
                .ifBlank { obj.edgeString("answer") }
                .takeIf { it.isNotBlank() }
            val priority = ((obj["priority"] as? JsonPrimitive)?.intOrNull ?: 2).coerceIn(1, 3)
            RecommendationItem(
                id = -(kotlin.math.abs(idSeed).coerceAtLeast(1L) + index + 1L),
                questionText = question,
                knowledgeTag = tag,
                reason = reason,
                answerText = answer,
                priority = priority,
                createdAt = EDGE_OFFLINE_CREATED_AT
            )
        }
    }

    // Salvage plain-text numbered items if a 1B model omits JSON brackets.
    val lines = trimmed.lines()
        .map { it.trim().replace(Regex("^\\d+[\\.、)）\\s]+"), "").trim() }
        .filter { it.length >= 8 }
        .take(maxCount)
    if (lines.isEmpty()) return emptyList()

    return lines.mapIndexed { index, line ->
        val tag = fallbackTags.getOrElse(index % fallbackTags.size) { defaultTag }
        RecommendationItem(
            id = -(kotlin.math.abs(idSeed).coerceAtLeast(1L) + index + 1L),
            questionText = line,
            knowledgeTag = tag,
            reason = appendEdgeOfflineMarker("围绕「$tag」的离线练习"),
            answerText = null,
            priority = 2,
            createdAt = EDGE_OFFLINE_CREATED_AT
        )
    }
}

private fun extractJsonRecommendations(text: String): List<JsonObject> {
    val arrayCandidate = extractDelimited(text, '[', ']')
    if (arrayCandidate != null) {
        val element: JsonElement? = runCatching { EdgeFallbackJson.parseToJsonElement(arrayCandidate) }.getOrNull()
        val objects = (element as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()
        if (objects.isNotEmpty()) return objects
    }
    val objectCandidate = extractDelimited(text, '{', '}')
    if (objectCandidate != null) {
        val obj = runCatching { EdgeFallbackJson.parseToJsonElement(objectCandidate) as? JsonObject }.getOrNull()
        if (obj != null) {
            val nested = (obj["items"] as? JsonArray ?: obj["recommendations"] as? JsonArray)
                ?.mapNotNull { it as? JsonObject }
                .orEmpty()
            if (nested.isNotEmpty()) return nested
            return listOf(obj)
        }
    }
    return emptyList()
}

private fun extractDelimited(text: String, open: Char, close: Char): String? {
    val start = text.indexOf(open)
    val end = text.lastIndexOf(close)
    if (start < 0 || end <= start) return null
    return text.substring(start, end + 1)
}

private fun JsonObject.edgeString(key: String): String {
    return (this[key] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
}

private fun appendEdgeOfflineMarker(reason: String): String {
    return if (reason.contains("端侧模型")) {
        reason
    } else {
        "$reason（端侧模型离线生成，未同步云端）"
    }
}

private const val EDGE_OFFLINE_CREATED_AT = "端侧离线"
