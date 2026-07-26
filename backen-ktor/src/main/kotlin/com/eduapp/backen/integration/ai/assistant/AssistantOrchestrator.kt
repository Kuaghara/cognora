package com.eduapp.backen.integration.ai.assistant

import com.eduapp.backen.api.dto.AgentTraceItem
import com.eduapp.backen.api.dto.AssistantAction
import com.eduapp.backen.api.dto.AssistantChatResponse
import com.eduapp.backen.config.DeepSeekConfig
import com.eduapp.backen.domain.model.AgentExecutionTrace
import com.eduapp.backen.domain.repository.AssistantHistoryRepository
import com.eduapp.backen.domain.repository.AssistantPersonaRepository
import com.eduapp.backen.integration.ai.ChatCompletionPort
import com.eduapp.backen.integration.ai.StreamingCompletionPort
import com.eduapp.backen.integration.ai.deepseek.DeepSeekMessage
import com.eduapp.backen.integration.ai.deepseek.DeepSeekStreamChunk
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.*
import org.slf4j.LoggerFactory

/**
 * 「AI 助学团」多智能体编排器。
 * 四角色：Solver + Reviewer（并行）→ Coach。
 * 8 个关键词工具在 LLM 前执行，直接回复型工具可跳过 LLM。
 */
class AssistantOrchestrator(
    private val chat: ChatCompletionPort,
    private val streaming: StreamingCompletionPort,
    private val personas: AssistantPersonaRepository,
    private val history: AssistantHistoryRepository,
    private val config: DeepSeekConfig,
    private val toolExecutor: AssistantToolExecutor,
) {
    private val logger = LoggerFactory.getLogger(AssistantOrchestrator::class.java)

    companion object {
        private const val FALLBACK_REPLY = "AI 助教暂时不可用，请稍后再试。你可以先描述题目关键信息，我稍后为你分析。"
        private const val DEFAULT_PERSONA_NAME = "学习教练"
        private const val DEFAULT_PERSONA_BIO = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }

    // ══════════════════════════════════════════════════════════════════════
    // 公开接口
    // ══════════════════════════════════════════════════════════════════════

    /** 同步对话：工具→并行 Solver+Reviewer→Coach→延迟计划。 */
    fun chat(
        userId: Long, spaceId: Long?, message: String, requestHistory: List<Pair<String, String>>,
        persistHistory: Boolean, useStoredHistory: Boolean,
    ): AssistantChatResponse {
        if (!config.enabled) {
            val toolTraces = toolExecutor.invokeAll(userId, spaceId, message)
            val toolReply = toolExecutor.buildDirectReply(message, toolTraces)
            if (toolReply != null) { if (persistHistory) runCatching { history.saveTurn(userId, message, toolReply) }; return AssistantChatResponse(toolReply, false, inferActions(message), toolTraces.map { it.toItem() }) }
            return AssistantChatResponse(FALLBACK_REPLY, true, inferActions(message), emptyList())
        }
        val (pn, pb) = resolvePersona(userId, spaceId)
        val hist = resolveAndSanitizeHistory(userId, useStoredHistory, requestHistory)

        val tTraces = mutableListOf<AgentExecutionTrace>().apply { addAll(toolExecutor.invokeAll(userId, spaceId, message)) }
        toolExecutor.buildDirectReply(message, tTraces)?.let { reply ->
            if (persistHistory) runCatching { history.saveTurn(userId, message, reply) }
            return AssistantChatResponse(reply, false, inferActions(message), tTraces.map { it.toItem() })
        }
        val enriched = toolExecutor.attachContext(message, tTraces)

        return runCatching {
            runBlocking {
                val sPair = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    runCatching { chat.chatTextWithMeta(buildSolverMessages(pn, pb, enriched), config.assistantPrimaryModel) }.onFailure { logger.warn("Solver failed: ${it.message}") }.getOrNull() to (System.currentTimeMillis() - t)
                }
                val rPair = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    runCatching { chat.chatTextWithMeta(buildReviewerMessages(pn, pb, enriched), config.assistantPrimaryModel) }.onFailure { logger.warn("Reviewer failed: ${it.message}") }.getOrNull() to (System.currentTimeMillis() - t)
                }
                val (sResult, sMs) = sPair.await(); val (rResult, rMs) = rPair.await()
                val solver = sResult?.content.orEmpty(); val reviewer = rResult?.content.orEmpty()
                if (solver.isBlank() && reviewer.isBlank()) {
                    withContext(Dispatchers.IO) { runSingleAgent(userId, enriched, pn, pb, hist, persistHistory) }
                } else {
                    val cStart = System.currentTimeMillis()
                    val coach = withContext(Dispatchers.IO) {
                        runCatching { chat.chatTextWithMeta(buildCoachMessages(pn, pb, enriched, solver, reviewer, hist), config.assistantPrimaryModel) }.onFailure { logger.warn("Coach failed: ${it.message}") }.getOrNull()
                    }
                    val cMs = System.currentTimeMillis() - cStart
                    if (coach == null || !coach.isSuccess) {
                        withContext(Dispatchers.IO) { runSingleAgent(userId, enriched, pn, pb, hist, persistHistory) }
                    } else {
                        val reply = normalizeReply(coach.content.orEmpty())
                        if (persistHistory) runCatching { history.saveTurn(userId, message, reply) }
                        toolExecutor.finalizeDeferred(userId, spaceId, message, reply, tTraces)
                        AssistantChatResponse(reply, false, inferActions(message), tTraces.map { it.toItem() } + buildAgentsTrace(sMs, rMs, cMs, pn, pb))
                    }
                }
            }
        }.getOrElse {
            logger.error("chat() orchestration failed for userId=$userId", it)
            runSingleAgent(userId, message, pn, pb, hist, persistHistory)
        }
    }

    /** 流式对话：工具→并行 Solver+Reviewer→流式 Coach→延迟计划。 */
    suspend fun chatStream(
        userId: Long, spaceId: Long?, message: String, requestHistory: List<Pair<String, String>>,
        persistHistory: Boolean, useStoredHistory: Boolean,
        emit: suspend (String, String) -> Unit, isCancelled: () -> Boolean,
    ) {
        suspend fun emitSafe(e: String, d: String) { if (!isCancelled()) emit(e, d) }
        val (pn, pb) = withContext(Dispatchers.IO) { resolvePersona(userId, spaceId) }
        var seq = 0L; emitSafe("start", buildStartJson(userId))

        if (!config.enabled) {
            emitSafe("stage", buildStageJson("auth_check", "AI 服务未启用"))
            emitSafe("delta", buildDeltaJson(FALLBACK_REPLY, seq++, "coach", pn))
            emitSafe("done", Json.encodeToString(AssistantChatResponse.serializer(), AssistantChatResponse(FALLBACK_REPLY, true, inferActions(message), emptyList())))
            return
        }

        val hist = withContext(Dispatchers.IO) { resolveAndSanitizeHistory(userId, useStoredHistory, requestHistory) }
        val tTraces = mutableListOf<AgentExecutionTrace>().apply { addAll(toolExecutor.invokeAll(userId, spaceId, message)) }
        toolExecutor.buildDirectReply(message, tTraces)?.let { reply ->
            if (persistHistory) withContext(Dispatchers.IO) { runCatching { history.saveTurn(userId, message, reply) } }
            emitSafe("delta", buildDeltaJson(reply, seq++, "coach", pn))
            val resp = AssistantChatResponse(reply, false, inferActions(message), tTraces.map { it.toItem() })
            emitSafe("done", Json.encodeToString(AssistantChatResponse.serializer(), resp)); return
        }
        val enriched = toolExecutor.attachContext(message, tTraces)

        try {
            emitSafe("stage", buildStageJson("coordinator_route", "协调员正在路由任务..."))

            val (sPair, rPair) = coroutineScope {
                val s = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val r = runCatching { chat.chatTextWithMeta(buildSolverMessages(pn, pb, enriched), config.assistantPrimaryModel) }.onFailure { logger.warn("Solver failed: ${it.message}") }.getOrNull()
                    r to (System.currentTimeMillis() - t)
                }
                val r = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val r = runCatching { chat.chatTextWithMeta(buildReviewerMessages(pn, pb, enriched), config.assistantPrimaryModel) }.onFailure { logger.warn("Reviewer failed: ${it.message}") }.getOrNull()
                    r to (System.currentTimeMillis() - t)
                }
                s.await() to r.await()
            }
            val (sCall, sMs) = sPair; val (rCall, rMs) = rPair
            val solverAns = sCall?.content.orEmpty(); val reviewerAns = rCall?.content.orEmpty()
            val coachMsgs = buildCoachMessages(pn, pb, enriched, solverAns, reviewerAns, hist)

            val replyBuilder = StringBuilder(); var hasDelta = false; val cStart = System.currentTimeMillis(); var cMs = 0L
            try {
                coroutineScope {
                    val channel = Channel<DeepSeekStreamChunk>(Channel.UNLIMITED)
                    val producer = launch(Dispatchers.IO) {
                        try { streaming.streamText(config.assistantPrimaryModel, coachMsgs, { channel.trySend(it) }, isCancelled, config.streamThinkingEnabled, config.streamExposeReasoning) } finally { channel.close() }
                    }
                    for (chunk in channel) {
                        if (isCancelled()) { producer.cancel(); break }
                        chunk.content?.let { emitSafe("delta", buildDeltaJson(it, seq++, "coach", pn)); replyBuilder.append(it); hasDelta = true }
                    }
                    producer.join()
                }
            } catch (se: Exception) {
                logger.warn("Coach stream failed: ${se.message}")
                val fb = withContext(Dispatchers.IO) { runCatching { chat.chatText(buildFallbackMessages(pn, pb, enriched, hist)) }.getOrDefault(FALLBACK_REPLY) }
                replyBuilder.clear(); replyBuilder.append(fb)
            }
            cMs = System.currentTimeMillis() - cStart
            var finalReply = normalizeReply(replyBuilder.toString()).ifBlank { FALLBACK_REPLY }
            if (!hasDelta && finalReply.isNotBlank()) emitSafe("delta", buildDeltaJson(finalReply, seq++, "coach", pn))
            if (persistHistory) withContext(Dispatchers.IO) { runCatching { history.saveTurn(userId, message, finalReply) } }
            toolExecutor.finalizeDeferred(userId, spaceId, message, finalReply, tTraces)
            val resp = AssistantChatResponse(finalReply, false, inferActions(message), tTraces.map { it.toItem() } + buildAgentsTrace(sMs, rMs, cMs, pn, pb))
            emitSafe("done", Json.encodeToString(AssistantChatResponse.serializer(), resp))
        } catch (e: Exception) {
            logger.error("chatStream() error for userId=$userId", e)
            if (!isCancelled()) emit("error", buildErrorJson("流式响应失败，请稍后重试", e.message ?: "unknown error"))
            emitSafe("done", Json.encodeToString(AssistantChatResponse.serializer(), AssistantChatResponse(FALLBACK_REPLY, true, inferActions(message), emptyList())))
        }
    }

    // ══════════════════════════════════════════════════════════════════════
    // 动作推断
    // ══════════════════════════════════════════════════════════════════════
    internal fun inferActions(message: String): List<AssistantAction> {
        val t = message.trim()
        if (Regex("""^(你好|您好|嗨|hi|hello|早上好|下午好|晚上好|几点了|今天天气|现在几点)[！!?？。.,\s]*$""", RegexOption.IGNORE_CASE).matches(t)) return emptyList()
        val acts = mutableListOf<AssistantAction>()
        if (t.contains("拍照") || t.contains("拍题") || t.contains("搜题")) acts += AssistantAction("OPEN_PHOTO_SOLVER", "去拍照解析")
        if (t.contains("背诵") || t.contains("默写") || t.contains("背课文")) acts += AssistantAction("OPEN_RECITE_CHECK", "去背诵检查")
        if (t.contains("错题")) acts += AssistantAction("OPEN_WRONGBOOK", "查看错题本")
        if (t.contains("计划") && (t.contains("新增") || t.contains("添加") || t.contains("制定"))) acts += AssistantAction("OPEN_PLAN_ADD", "去添加计划")
        if (t.contains("计划") && t.contains("删除")) acts += AssistantAction("OPEN_PLAN_DELETE", "删除计划")
        if (t.contains("目标日") || t.contains("考试日") || t.contains("倒计时")) acts += AssistantAction("OPEN_TARGET_DATE_EDITOR", "设置目标日")
        return acts.distinctBy { it.type }.take(6)
    }

    // ══════════════════════════════════════════════════════════════════════
    // 私有辅助
    // ══════════════════════════════════════════════════════════════════════
    private fun resolvePersona(uid: Long, sid: Long?): Pair<String, String> {
        if (sid == null) return DEFAULT_PERSONA_NAME to DEFAULT_PERSONA_BIO
        return try { val r = personas.getOrCreateDefault(uid, sid); r.assistantName to r.assistantBio } catch (e: Exception) { logger.warn("Persona failed: ${e.message}"); DEFAULT_PERSONA_NAME to DEFAULT_PERSONA_BIO }
    }

    private fun resolveAndSanitizeHistory(uid: Long, useStored: Boolean, req: List<Pair<String, String>>): List<DeepSeekMessage> {
        val raw = if (useStored) {
            try { val s = history.findRecentByUser(uid, 10); if (s.isNotEmpty()) s.map { it.role to it.content } else req } catch (e: Exception) { logger.warn("History failed: ${e.message}"); req }
        } else req
        return raw.takeLast(8).map { (r, c) -> DeepSeekMessage(if (r.lowercase() == "assistant") "assistant" else "user", c.replace(Regex("\\s+"), " ").take(420)) }
    }

    private fun runSingleAgent(uid: Long, msg: String, pn: String, pb: String, hist: List<DeepSeekMessage>, persist: Boolean): AssistantChatResponse {
        val reply = try { normalizeReply(chat.chatText(buildFallbackMessages(pn, pb, msg, hist))) } catch (e: Exception) { logger.error("Single-agent fallback failed", e); FALLBACK_REPLY }
        if (persist) runCatching { history.saveTurn(uid, msg, reply) }
        return AssistantChatResponse(reply, true, inferActions(msg), emptyList())
    }

    private fun buildAgentsTrace(sMs: Long, rMs: Long, cMs: Long, pn: String, pb: String) = listOf(
        AgentTraceItem("解题员", "SUCCESS", sMs), AgentTraceItem("反思员", "SUCCESS", rMs),
        AgentTraceItem("学习教练", "SUCCESS", cMs), AgentTraceItem("CustomAssistant", "APPLIED", summary = "名称=$pn；人设=$pb")
    )
    private fun AgentExecutionTrace.toItem() = AgentTraceItem(agentName = agent, status = status, durationMs = durationMs, summary = message)
    private fun normalizeReply(t: String) = t.replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "").replace(Regex("[*#]+"), "").trim().take(520)

    // ══════════════════════════════════════════════════════════════════════
    // Prompt builders
    // ══════════════════════════════════════════════════════════════════════
    private fun buildSolverMessages(pn: String, pb: String, msg: String) = listOf(
        DeepSeekMessage("system", "你是学习助手，当前扮演解题员，输出纯文本。\n你需要严格遵循以下自定义助教设定并保持一致：\n- 助教名称：$pn\n- 助教人设：$pb"),
        DeepSeekMessage("user", "你是解题员 Solver。\n请围绕用户问题给出简洁可执行的解题思路，输出纯文本。\n要求：\n1. 提取已知条件与目标；\n2. 给出 2~4 步可执行步骤；\n3. 不要输出 Markdown。\n请在表达风格上体现助教设定：名称=$pn，人设=$pb。\n\n用户问题：$msg")
    )
    private fun buildReviewerMessages(pn: String, pb: String, msg: String) = listOf(
        DeepSeekMessage("system", "你是学习助手，当前扮演反思员，输出纯文本。\n你需要严格遵循以下自定义助教设定并保持一致：\n- 助教名称：$pn\n- 助教人设：$pb"),
        DeepSeekMessage("user", "你是反思员 Reviewer。\n请识别用户问题中最可能的错误点与风险，输出纯文本。\n要求：\n1. 给出 1~3 条风险提示；\n2. 每条尽量简短；\n3. 不要输出 Markdown。\n请在表达风格上体现助教设定：名称=$pn，人设=$pb。\n\n用户问题：$msg")
    )
    private fun buildCoachMessages(pn: String, pb: String, msg: String, solver: String, reviewer: String, hist: List<DeepSeekMessage>) = buildList {
        add(DeepSeekMessage("system", "你是学习助手，当前扮演学习教练，输出纯文本。\n你需要严格遵循以下自定义助教设定并保持一致：\n- 助教名称：$pn\n- 助教人设：$pb"))
        addAll(hist); add(DeepSeekMessage("user", "你是学习教练 Coach，请综合解题员与反思员结论，给学生最终答复。\n输出要求：\n1. 中文，具体可执行，20~320字；\n2. 结构建议：思路 -> 步骤 -> 结论 -> 易错点；\n3. 不要输出 Markdown。\n\n原始问题：$msg\n解题员建议：$solver\n反思员风险：$reviewer"))
    }
    private fun buildFallbackMessages(pn: String, pb: String, msg: String, hist: List<DeepSeekMessage>) = buildList {
        val sys = buildString {
            append("你是中小学生学习助教，请用中文回答。\n回答必须具体可执行，优先给出步骤，不要空泛鼓励。\n如果是学科题目：按\"思路 -> 步骤 -> 结论 -> 易错点\"组织。\n如果信息不足：明确缺少信息，并告诉学生下一步需要补充什么。\n字数控制在 20~320 字。")
            if (pn != DEFAULT_PERSONA_NAME || pb != DEFAULT_PERSONA_BIO) append("\n助教名称：$pn\n助教人设：$pb")
        }
        add(DeepSeekMessage("system", sys)); addAll(hist); add(DeepSeekMessage("user", msg))
    }

    // ══════════════════════════════════════════════════════════════════════
    // SSE JSON builders
    // ══════════════════════════════════════════════════════════════════════
    private fun buildStartJson(uid: Long) = buildJsonObject { put("event", "start"); put("stage", "init"); put("message", "助教协作编排已启动"); putJsonObject("payload") { put("userId", uid); put("module", "assistant") } }.toString()
    private fun buildStageJson(stage: String, msg: String) = buildJsonObject { put("event", "stage"); put("stage", stage); put("message", msg) }.toString()
    private fun buildDeltaJson(text: String, seq: Long, aid: String, aname: String) = buildJsonObject { put("event", "delta"); put("stage", "answer"); put("delta", text); putJsonObject("payload") { put("channel", "final"); put("field", "content"); put("agentId", aid); put("agentName", aname); put("seq", seq) } }.toString()
    private fun buildErrorJson(msg: String, detail: String) = buildJsonObject { put("event", "error"); put("message", msg); putJsonObject("error") { put("code", "STREAM_ERROR"); put("message", detail) } }.toString()
}
