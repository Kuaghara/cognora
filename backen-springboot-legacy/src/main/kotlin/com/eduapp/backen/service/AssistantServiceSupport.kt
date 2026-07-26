package com.eduapp.backen.service

/** AI助学团支撑工具集，包含指标统计、系统提示词构建、回复规范化、意图推断和fallback策略。 */

import com.eduapp.backen.ai.orchestration.AgentAction
import com.eduapp.backen.ai.orchestration.AgentExecutionTrace
import com.eduapp.backen.dto.request.AssistantHistoryItemRequest
import com.eduapp.backen.dto.response.AssistantAction
import com.eduapp.backen.dto.response.AssistantAgentTrace
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekErrorType
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicLong

internal data class StreamEventState(
    var lastSeq: Long = 0
) {
    fun nextSeq(): Long {
        lastSeq += 1
        return lastSeq
    }
}

internal enum class FallbackReason {
    TIMEOUT,
    AUTH,
    NETWORK,
    SERVICE_UNAVAILABLE,
    LOW_QUALITY,
    INVALID_INPUT,
    UNKNOWN
}

internal class AssistantMetrics {
    private val total = AtomicLong(0)
    private val fallback = AtomicLong(0)
    private val timeout = AtomicLong(0)
    private val totalLatencyMs = AtomicLong(0)
    private val recentLatency = ConcurrentLinkedQueue<Long>()
    private val maxSamples = 512

    fun record(durationMs: Long, fromFallback: Boolean, isTimeout: Boolean) {
        val normalized = durationMs.coerceAtLeast(0)
        total.incrementAndGet()
        totalLatencyMs.addAndGet(normalized)
        if (fromFallback) fallback.incrementAndGet()
        if (isTimeout) timeout.incrementAndGet()
        recentLatency.offer(normalized)
        // 固定窗口采样，避免指标内存无限增长。
        while (recentLatency.size > maxSamples) {
            recentLatency.poll()
        }
    }

    fun snapshot(): MetricsSnapshot {
        val all = total.get().coerceAtLeast(1)
        val fallbackCount = fallback.get()
        val timeoutCount = timeout.get()
        val successCount = (all - fallbackCount).coerceAtLeast(0)
        val sample = recentLatency.toList().sorted()
        val p95 = percentile(sample, 95)
        return MetricsSnapshot(
            successRate = successCount.toDouble() / all.toDouble(),
            timeoutRate = timeoutCount.toDouble() / all.toDouble(),
            avgLatencyMs = totalLatencyMs.get().toDouble() / all.toDouble(),
            p95LatencyMs = p95
        )
    }

    private fun percentile(sorted: List<Long>, p: Int): Double {
        if (sorted.isEmpty()) return 0.0
        val clamped = p.coerceIn(1, 100)
        val rank = Math.ceil((clamped / 100.0) * sorted.size).toInt().coerceAtLeast(1)
        return sorted[rank - 1].toDouble()
    }
}

internal data class MetricsSnapshot(
    val successRate: Double,
    val timeoutRate: Double,
    val avgLatencyMs: Double,
    val p95LatencyMs: Double
)

internal fun buildAssistantSystemPromptText(personaProfile: AssistantPersonaProfile): String {
    val planRule = if (personaProfile.proactivePlan) {
        "在回答末尾主动补充 1 条 20 字以内的学习计划建议。"
    } else {
        "只有用户明确要求计划时才给计划建议。"
    }
    return """
            你是中小学生学习助教，请用中文回答。
            回答必须具体可执行，优先给出步骤，不要空泛鼓励。
            如果是学科题目：按“思路 -> 步骤 -> 结论 -> 易错点”组织。
            如果信息不足：明确缺少信息，并告诉学生下一步需要补充什么。
            字数控制在 20~320 字。
            你的助理名片：
            - 名称：${personaProfile.assistantName}
            - 语气风格：${personaProfile.tone}
            - 回答风格：${personaProfile.responseStyle}
            - 计划习惯：$planRule
        """.trimIndent()
}

internal fun buildAssistantUserPromptText(
    history: List<AssistantHistoryItemRequest>,
    message: String,
    context: String
): String {
    val historyText = history.joinToString(separator = "\n") { item ->
        val role = if (item.role.equals("assistant", ignoreCase = true)) "助教" else "学生"
        "$role: ${item.content}"
    }.ifBlank { "无" }

    return """
            学生学习背景：$context
            历史对话：
            $historyText
            本轮问题：$message
        """.trimIndent()
}

internal fun normalizeAssistantReply(raw: String, userMessage: String = ""): String {
    val cleaned = raw
        .removePrefix("```markdown")
        .removePrefix("```text")
        .removePrefix("```")
        .removeSuffix("```")
        .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
        .removePrefix("回复：")
        .removePrefix("回复:")
        .trim()
        .replace("\r", "")
        .take(520)

    val lightReply = assistantRewriteForLightConversation(userMessage, cleaned)
    if (lightReply != cleaned) return lightReply.take(180)

    if (!shouldPreferShortReply(userMessage)) return cleaned

    val compact = cleaned
        .replace(Regex("\\s+"), " ")
        .trim()

    val sentenceBased = compact
        .split(Regex("(?<=[。！？!?])"))
        .map { it.trim() }
        .filter { it.isNotBlank() }
        .take(2)
        .joinToString("")

    return (if (sentenceBased.isNotBlank()) sentenceBased else compact).take(180)
}

internal fun isLowQualityAssistantReply(text: String): Boolean {
    if (text.isBlank() || text.length < 12) return true
    val badPatterns = listOf(
        "请稍后重试",
        "我无法回答",
        "作为AI",
        "作为 ai",
        "as an ai",
        "as a language model",
        "无法提供",
        "不知道",
        "系统繁忙",
        "抱歉，我暂时无法"
    )
    return badPatterns.any { text.contains(it, ignoreCase = true) }
}

internal fun fallbackReasonFromResult(result: DeepSeekCallResult): FallbackReason {
    return when (result.errorType) {
        DeepSeekErrorType.TIMEOUT -> FallbackReason.TIMEOUT
        DeepSeekErrorType.AUTH -> FallbackReason.AUTH
        DeepSeekErrorType.NETWORK -> FallbackReason.NETWORK
        DeepSeekErrorType.SERVICE_UNAVAILABLE -> FallbackReason.SERVICE_UNAVAILABLE
        DeepSeekErrorType.UNKNOWN, null -> FallbackReason.UNKNOWN
    }
}

internal fun fallbackReplyForReason(reason: FallbackReason): String {
    return when (reason) {
        FallbackReason.TIMEOUT -> "当前未获取到模型回复（请求超时），请稍后重试。"
        FallbackReason.AUTH -> "当前未获取到模型回复（服务认证失败），请联系管理员。"
        FallbackReason.NETWORK -> "当前未获取到模型回复（网络异常），请稍后重试。"
        FallbackReason.SERVICE_UNAVAILABLE -> "当前未获取到模型回复（服务暂时不可用），请稍后重试。"
        FallbackReason.LOW_QUALITY -> "当前回复质量不稳定，请补充题目细节后重试。"
        FallbackReason.INVALID_INPUT -> "输入为空，请补充问题后重试。"
        FallbackReason.UNKNOWN -> "当前未获取到模型回复，请稍后重试。"
    }
}

internal fun emitInChunks(
    text: String,
    onDelta: (field: String, text: String) -> Unit,
    isCancelled: () -> Boolean,
    field: String
) {
    text.chunked(24).forEach { chunk ->
        if (isCancelled()) throw CancellationException("client disconnected")
        onDelta(field, chunk)
    }
}

internal fun fallbackReasonFromError(error: Throwable): FallbackReason {
    val message = error.message.orEmpty().lowercase()
    return when {
        message.contains("timeout") || message.contains("超时") -> FallbackReason.TIMEOUT
        message.contains("api key") || message.contains("auth") || message.contains("401") || message.contains("403") ||
            message.contains("鉴权") || message.contains("认证") -> FallbackReason.AUTH
        message.contains("network") || message.contains("connect") || message.contains("connection") ||
            message.contains("网络") || message.contains("连接") -> FallbackReason.NETWORK
        message.contains("429") || message.contains("500") || message.contains("502") || message.contains("503") ||
            message.contains("504") || message.contains("unavailable") || message.contains("circuit") ||
            message.contains("不可用") || message.contains("熔断") -> FallbackReason.SERVICE_UNAVAILABLE
        else -> FallbackReason.UNKNOWN
    }
}

internal fun mapAssistantActions(actions: List<AgentAction>): List<AssistantAction> {
    return actions.map { action ->
        AssistantAction(
            type = action.type,
            label = action.label
        )
    }
}

internal fun assistantInferActionsForMessage(message: String): List<AssistantAction> {
    val normalized = message.lowercase()
    val result = mutableListOf<AssistantAction>()
    val hasPlanContext = normalized.contains("计划")

    if (shouldOpenPhotoSolver(normalized)) {
        result += AssistantAction(type = "OPEN_PHOTO_SOLVER", label = "去拍照解析")
    }
    if (RECITE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
        result += AssistantAction(type = "OPEN_RECITE_CHECK", label = "去背诵检查")
    }
    if (WRONGBOOK_INTENT_KEYWORDS.any { normalized.contains(it) }) {
        result += AssistantAction(type = "OPEN_WRONGBOOK", label = "查看错题本")
    }
    if (
        PLAN_ADD_INTENT_KEYWORDS.any { normalized.contains(it) } ||
        (hasPlanContext && PLAN_ADD_VERBS.any { normalized.contains(it) })
    ) {
        result += AssistantAction(type = "OPEN_PLAN_ADD", label = "去添加计划")
    }
    if (
        PLAN_DELETE_INTENT_KEYWORDS.any { normalized.contains(it) } ||
        (hasPlanContext && PLAN_DELETE_VERBS.any { normalized.contains(it) })
    ) {
        result += AssistantAction(type = "OPEN_PLAN_DELETE", label = "去删除计划")
    }
    if (TARGET_DATE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
        result += AssistantAction(type = "OPEN_TARGET_DATE_EDITOR", label = "去设置目标日")
    }

    return result.distinctBy { it.type }.take(6)
}

private fun shouldPreferShortReply(userMessage: String): Boolean {
    if (userMessage.isBlank()) return false
    val normalized = userMessage.lowercase()
    return SHORT_REPLY_KEYWORDS.any { normalized.contains(it) }
}

private fun shouldOpenPhotoSolver(normalizedMessage: String): Boolean {
    val hasPhotoKeyword = PHOTO_INTENT_KEYWORDS.any { normalizedMessage.contains(it) }
    if (!hasPhotoKeyword) return false

    val isReviewContext = PHOTO_SUPPRESS_CONTEXT_KEYWORDS.any { normalizedMessage.contains(it) }
    val hasExplicitOpenIntent = PHOTO_EXPLICIT_OPEN_KEYWORDS.any { normalizedMessage.contains(it) }
    if (isReviewContext && !hasExplicitOpenIntent) return false

    val hasActionVerb = PHOTO_ACTION_HINTS.any { normalizedMessage.contains(it) }
    val isVeryShortPhotoCommand =
        normalizedMessage.length <= 6 && (normalizedMessage.contains("拍照") || normalizedMessage.contains("拍题"))

    return hasExplicitOpenIntent || hasActionVerb || isVeryShortPhotoCommand
}

internal fun mergeAssistantActions(
    primary: List<AssistantAction>,
    fallback: List<AssistantAction>
): List<AssistantAction> {
    val merged = LinkedHashMap<String, AssistantAction>()
    (primary + fallback).forEach { action ->
        if (action.type.isNotBlank()) {
            merged.putIfAbsent(action.type, action)
        }
    }
    return merged.values.take(6)
}

internal fun assistantFilterActionsByMessage(
    message: String,
    actions: List<AssistantAction>
): List<AssistantAction> {
    if (actions.isEmpty()) return actions
    val normalized = message.lowercase()
    if (isLightConversationMessage(normalized)) return emptyList()
    return actions.filter { action ->
        when (action.type) {
            "OPEN_PHOTO_SOLVER" -> shouldOpenPhotoSolver(normalized)
            else -> true
        }
    }.distinctBy { it.type }.take(6)
}

private fun assistantRewriteForLightConversation(userMessage: String, reply: String): String {
    val normalized = userMessage.lowercase()
    if (!isLightConversationMessage(normalized)) return reply

    return when {
        WEATHER_INTENT_KEYWORDS.any { normalized.contains(it) } ->
            "我这边无法直接查询实时天气，建议查看手机天气应用。"
        TIME_INTENT_KEYWORDS.any { normalized.contains(it) } ->
            "我这边无法直接读取当前时间，建议看一下系统时钟。"
        GREETING_INTENT_KEYWORDS.any { normalized.contains(it) } ->
            "你好，我在。你可以直接告诉我想解决的问题。"
        else -> {
            val compact = reply.replace(Regex("\\s+"), " ").trim()
            val sentenceBased = compact
                .split(Regex("(?<=[。！？!?])"))
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .take(2)
                .joinToString("")
            if (LIGHT_FORCE_STUDY_KEYWORDS.any { compact.contains(it) }) {
                "收到，你可以继续提问，我会直接回答你当前的问题。"
            } else {
                (if (sentenceBased.isNotBlank()) sentenceBased else compact).take(140)
            }
        }
    }
}

private fun isLightConversationMessage(normalizedMessage: String): Boolean {
    if (normalizedMessage.isBlank()) return false
    if (LEARNING_MESSAGE_KEYWORDS.any { normalizedMessage.contains(it) }) return false
    return LIGHT_CHAT_KEYWORDS.any { normalizedMessage.contains(it) }
}

internal fun mapAssistantTrace(traces: List<AgentExecutionTrace>): List<AssistantAgentTrace> {
    return traces.map { trace ->
        AssistantAgentTrace(
            agent = trace.agent,
            status = trace.status,
            model = trace.model,
            durationMs = trace.durationMs,
            message = trace.message
        )
    }
}

internal fun appendPersonaTrace(
    traces: List<AssistantAgentTrace>,
    persona: AssistantPersonaProfile
): List<AssistantAgentTrace> {
    val marker = AssistantAgentTrace(
        agent = "CustomAssistant",
        status = "APPLIED",
        message = "名称=${persona.assistantName}；人设=${persona.assistantBio}"
    )
    return traces + marker
}

private val PHOTO_INTENT_KEYWORDS = listOf(
    "拍照搜题",
    "拍题",
    "拍照解题",
    "拍照做题",
    "题目拍照",
    "题图",
    "搜题",
    "拍一下",
    "拍照"
)

private val PHOTO_EXPLICIT_OPEN_KEYWORDS = listOf(
    "去拍照搜题",
    "打开拍照搜题",
    "进入拍照搜题",
    "我要拍照搜题",
    "我想拍照搜题",
    "帮我拍照搜题"
)

private val PHOTO_ACTION_HINTS = listOf(
    "去拍照",
    "打开",
    "进入",
    "我要",
    "我想",
    "帮我",
    "现在拍"
)

private val PHOTO_SUPPRESS_CONTEXT_KEYWORDS = listOf(
    "复盘",
    "总结",
    "整理",
    "归纳",
    "回顾",
    "讲评",
    "错因"
)

private val SHORT_REPLY_KEYWORDS = listOf(
    "简短",
    "短一点",
    "一句话",
    "三句话",
    "精简",
    "简要",
    "简单说",
    "快速说",
    "别太长",
    "长话短说"
)

private val WEATHER_INTENT_KEYWORDS = listOf(
    "天气",
    "下雨",
    "降温",
    "气温",
    "温度",
    "晴天",
    "阴天"
)

private val TIME_INTENT_KEYWORDS = listOf(
    "几点",
    "时间",
    "日期",
    "星期几",
    "几号"
)

private val GREETING_INTENT_KEYWORDS = listOf(
    "你好",
    "在吗",
    "谢谢",
    "晚安",
    "早上好"
)

private val LIGHT_CHAT_KEYWORDS = (
    WEATHER_INTENT_KEYWORDS +
        TIME_INTENT_KEYWORDS +
        GREETING_INTENT_KEYWORDS +
        listOf("聊聊", "闲聊", "讲个笑话")
)

private val LEARNING_MESSAGE_KEYWORDS = listOf(
    "学习",
    "复习",
    "计划",
    "提分",
    "考试",
    "刷题",
    "题目",
    "拍照搜题",
    "拍题",
    "错题",
    "背诵",
    "朗读",
    "默写",
    "知识点",
    "真题",
    "政治",
    "英语",
    "四级",
    "六级",
    "考研",
    "作文",
    "阅读",
    "听力",
    "单词",
    "数学",
    "语文",
    "物理",
    "化学"
)

private val LIGHT_FORCE_STUDY_KEYWORDS = listOf(
    "回归复习",
    "学习主线",
    "今日计划",
    "立即执行",
    "核心弱项"
)

private val RECITE_INTENT_KEYWORDS = listOf(
    "背诵检查",
    "背诵",
    "朗读检查",
    "朗读",
    "默写",
    "背课文"
)

private val WRONGBOOK_INTENT_KEYWORDS = listOf(
    "错题本",
    "复习错题",
    "错题复盘",
    "错题复习",
    "看错题",
    "错题"
)

private val PLAN_ADD_INTENT_KEYWORDS = listOf(
    "新增计划",
    "添加计划",
    "创建计划",
    "安排计划",
    "计划编排",
    "加入计划"
)

private val PLAN_ADD_VERBS = listOf(
    "新增",
    "添加",
    "创建",
    "安排",
    "编排"
)

private val PLAN_DELETE_INTENT_KEYWORDS = listOf(
    "删除计划",
    "移除计划",
    "取消计划",
    "删计划"
)

private val PLAN_DELETE_VERBS = listOf(
    "删除",
    "移除",
    "取消",
    "删"
)

private val TARGET_DATE_INTENT_KEYWORDS = listOf(
    "目标日",
    "目标日期",
    "考试日",
    "倒计时"
)
