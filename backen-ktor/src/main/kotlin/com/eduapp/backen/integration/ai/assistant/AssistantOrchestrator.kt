// TODO(P3-tools) 工具调用与延迟计划创建（8 个关键词工具、日期解析）暂未实现，等 P3 迭代补全。

package com.eduapp.backen.integration.ai.assistant

import com.eduapp.backen.api.dto.AgentTraceItem
import com.eduapp.backen.api.dto.AssistantAction
import com.eduapp.backen.api.dto.AssistantChatResponse
import com.eduapp.backen.config.DeepSeekConfig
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
 *
 * 四角色架构：Coordinator（路由/调度）→ Solver（解题员）+ Reviewer（反思员，与 Solver 并行）→ Coach（学习教练，最终答复）。
 * 提供同步 [chat] 与流式 [chatStream] 两个公开接口，供路由层调用，无 Spring 依赖。
 *
 * TODO(P3-tools) 工具调用与延迟计划创建暂未实现。
 */
class AssistantOrchestrator(
    private val chat: ChatCompletionPort,
    private val streaming: StreamingCompletionPort,
    private val personas: AssistantPersonaRepository,
    private val history: AssistantHistoryRepository,
    private val config: DeepSeekConfig,
) {
    private val logger = LoggerFactory.getLogger(AssistantOrchestrator::class.java)

    companion object {
        private const val FALLBACK_REPLY =
            "AI 助教暂时不可用，请稍后再试。你可以先描述题目关键信息，我稍后为你分析。"
        private const val DEFAULT_PERSONA_NAME = "学习教练"
        private const val DEFAULT_PERSONA_BIO =
            "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
    }

    // ══════════════════════════════════════════════════════════════════════
    // 公开接口
    // ══════════════════════════════════════════════════════════════════════

    /**
     * 同步多智能体对话。
     * 内部用 [async] 并行跑 Solver + Reviewer，再由 Coach 汇总输出。
     * 任一步失败自动降级到单体模式；单体也失败则返回兜底文案。
     * 调用方应在 IO 线程上调用本函数（本函数内部用 runBlocking 获取协程并发）。
     */
    fun chat(
        userId: Long,
        spaceId: Long?,
        message: String,
        requestHistory: List<Pair<String, String>>,
        persistHistory: Boolean,
        useStoredHistory: Boolean,
    ): AssistantChatResponse {
        if (!config.enabled) {
            return AssistantChatResponse(
                reply = FALLBACK_REPLY,
                fromFallback = true,
                actions = inferActions(message),
                agentsTrace = emptyList(),
            )
        }

        val (personaName, personaBio) = resolvePersona(userId, spaceId)
        val sanitizedHistory = resolveAndSanitizeHistory(userId, useStoredHistory, requestHistory)

        return try {
            runBlocking {
                // ── 并行 Solver + Reviewer ──
                val solverDeferred = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val r = runCatching {
                        chat.chatTextWithMeta(
                            buildSolverMessages(personaName, personaBio, message),
                            config.assistantPrimaryModel,
                        )
                    }.onFailure { logger.warn("Solver failed: ${it.message}") }.getOrNull()
                    r to (System.currentTimeMillis() - t)
                }
                val reviewerDeferred = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val r = runCatching {
                        chat.chatTextWithMeta(
                            buildReviewerMessages(personaName, personaBio, message),
                            config.assistantPrimaryModel,
                        )
                    }.onFailure { logger.warn("Reviewer failed: ${it.message}") }.getOrNull()
                    r to (System.currentTimeMillis() - t)
                }

                val (solverCallResult, solverMs) = solverDeferred.await()
                val (reviewerCallResult, reviewerMs) = reviewerDeferred.await()

                val solverAnswer = solverCallResult?.content.orEmpty()
                val reviewerAnswer = reviewerCallResult?.content.orEmpty()

                if (solverAnswer.isBlank() && reviewerAnswer.isBlank()) {
                    // 双路均无结果 → 单体降级
                    withContext(Dispatchers.IO) {
                        runSingleAgentChat(userId, message, personaName, personaBio, sanitizedHistory, persistHistory)
                    }
                } else {
                    val coachStartMs = System.currentTimeMillis()
                    val coachResult = withContext(Dispatchers.IO) {
                        runCatching {
                            chat.chatTextWithMeta(
                                buildCoachMessages(personaName, personaBio, message, solverAnswer, reviewerAnswer, sanitizedHistory),
                                config.assistantPrimaryModel,
                            )
                        }.onFailure { logger.warn("Coach failed: ${it.message}") }.getOrNull()
                    }
                    val coachMs = System.currentTimeMillis() - coachStartMs

                    if (coachResult == null || !coachResult.isSuccess) {
                        withContext(Dispatchers.IO) {
                            runSingleAgentChat(userId, message, personaName, personaBio, sanitizedHistory, persistHistory)
                        }
                    } else {
                        val reply = normalizeReply(coachResult.content.orEmpty())
                        if (persistHistory) {
                            withContext(Dispatchers.IO) { runCatching { history.saveTurn(userId, message, reply) } }
                        }
                        AssistantChatResponse(
                            reply = reply,
                            fromFallback = false,
                            actions = inferActions(message),
                            agentsTrace = buildAgentsTrace(solverMs, reviewerMs, coachMs, personaName, personaBio),
                        )
                    }
                }
            }
        } catch (e: Exception) {
            logger.error("chat() orchestration failed for userId=$userId", e)
            runSingleAgentChat(userId, message, personaName, personaBio, sanitizedHistory, persistHistory)
        }
    }

    /**
     * 流式多智能体对话（SSE）。
     * 先用 [async] 并行跑 Solver + Reviewer，再把 Coach 答复以流式推送给调用方。
     * [emit] 回调发送 SSE 帧（event 名 + data JSON 字符串）；"done" 帧由本方法在末尾发出。
     */
    suspend fun chatStream(
        userId: Long,
        spaceId: Long?,
        message: String,
        requestHistory: List<Pair<String, String>>,
        persistHistory: Boolean,
        useStoredHistory: Boolean,
        emit: suspend (event: String, dataJson: String) -> Unit,
        isCancelled: () -> Boolean,
    ) {
        // 每次 emit 前检查取消标志
        suspend fun emitSafe(event: String, dataJson: String) {
            if (!isCancelled()) emit(event, dataJson)
        }

        val (personaName, personaBio) = withContext(Dispatchers.IO) { resolvePersona(userId, spaceId) }
        var seqCounter = 0L

        emitSafe("start", buildStartJson(userId))

        if (!config.enabled) {
            emitSafe("stage", buildStageJson("auth_check", "AI 服务未启用"))
            emitSafe("delta", buildDeltaJson(FALLBACK_REPLY, seqCounter++, "coach", personaName))
            val response = AssistantChatResponse(
                reply = FALLBACK_REPLY, fromFallback = true,
                actions = inferActions(message), agentsTrace = emptyList(),
            )
            emitSafe("done", Json.encodeToString(AssistantChatResponse.serializer(), response))
            return
        }

        try {
            val sanitizedHistory = withContext(Dispatchers.IO) {
                resolveAndSanitizeHistory(userId, useStoredHistory, requestHistory)
            }

            emitSafe("stage", buildStageJson("coordinator_route", "协调员正在路由任务..."))
            emitSafe("stage", buildStageJson("solver_stream", "解题员正在分析..."))
            emitSafe("stage", buildStageJson("reviewer_stream", "反思员正在识别风险..."))

            // ── 并行 Solver + Reviewer ──
            val (solverPair, reviewerPair) = coroutineScope {
                val s = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val r = runCatching {
                        chat.chatTextWithMeta(
                            buildSolverMessages(personaName, personaBio, message),
                            config.assistantPrimaryModel,
                        )
                    }.onFailure { logger.warn("Solver failed: ${it.message}") }.getOrNull()
                    r to (System.currentTimeMillis() - t)
                }
                val r = async(Dispatchers.IO) {
                    val t = System.currentTimeMillis()
                    val r = runCatching {
                        chat.chatTextWithMeta(
                            buildReviewerMessages(personaName, personaBio, message),
                            config.assistantPrimaryModel,
                        )
                    }.onFailure { logger.warn("Reviewer failed: ${it.message}") }.getOrNull()
                    r to (System.currentTimeMillis() - t)
                }
                s.await() to r.await()
            }

            val (solverCallResult, solverMs) = solverPair
            val (reviewerCallResult, reviewerMs) = reviewerPair
            val solverAnswer = solverCallResult?.content.orEmpty()
            val reviewerAnswer = reviewerCallResult?.content.orEmpty()

            val coachMessages = buildCoachMessages(
                personaName, personaBio, message, solverAnswer, reviewerAnswer, sanitizedHistory,
            )

            // ── 流式 Coach（用 Channel 桥接同步 onChunk → suspend emit）──
            val finalReplyBuilder = StringBuilder()
            var hasDelta = false
            val coachStartMs = System.currentTimeMillis()
            var coachMs = 0L

            try {
                coroutineScope {
                    val channel = Channel<DeepSeekStreamChunk>(Channel.UNLIMITED)
                    val producerJob = launch(Dispatchers.IO) {
                        try {
                            streaming.streamText(
                                model = config.assistantPrimaryModel,
                                messages = coachMessages,
                                onChunk = { chunk -> channel.trySend(chunk) },
                                isCancelled = isCancelled,
                                thinkingEnabled = config.streamThinkingEnabled,
                                includeReasoning = config.streamExposeReasoning,
                            )
                        } finally {
                            channel.close()
                        }
                    }
                    for (chunk in channel) {
                        if (isCancelled()) {
                            producerJob.cancel()
                            break
                        }
                        if (!chunk.content.isNullOrEmpty()) {
                            emitSafe("delta", buildDeltaJson(chunk.content, seqCounter++, "coach", personaName))
                            finalReplyBuilder.append(chunk.content)
                            hasDelta = true
                        }
                    }
                    producerJob.join()
                }
            } catch (streamEx: Exception) {
                logger.warn("Coach stream failed, falling back to single-agent: ${streamEx.message}")
                val fallback = withContext(Dispatchers.IO) {
                    runCatching {
                        chat.chatText(buildFallbackMessages(personaName, personaBio, message, sanitizedHistory))
                    }.getOrDefault(FALLBACK_REPLY)
                }
                finalReplyBuilder.clear()
                finalReplyBuilder.append(fallback)
            }
            coachMs = System.currentTimeMillis() - coachStartMs

            val finalReply = normalizeReply(finalReplyBuilder.toString()).ifBlank { FALLBACK_REPLY }

            if (!hasDelta && finalReply.isNotBlank()) {
                emitSafe("delta", buildDeltaJson(finalReply, seqCounter++, "coach", personaName))
            }

            if (persistHistory) {
                withContext(Dispatchers.IO) { runCatching { history.saveTurn(userId, message, finalReply) } }
            }

            val finalResponse = AssistantChatResponse(
                reply = finalReply,
                fromFallback = false,
                actions = inferActions(message),
                agentsTrace = buildAgentsTrace(solverMs, reviewerMs, coachMs, personaName, personaBio),
            )
            emitSafe("done", Json.encodeToString(AssistantChatResponse.serializer(), finalResponse))

        } catch (e: Exception) {
            logger.error("chatStream() error for userId=$userId", e)
            if (!isCancelled()) emit("error", buildErrorJson("流式响应失败，请稍后重试", e.message ?: "unknown error"))
            val fallbackResp = AssistantChatResponse(
                reply = FALLBACK_REPLY, fromFallback = true,
                actions = inferActions(message), agentsTrace = emptyList(),
            )
            if (!isCancelled()) emit("done", Json.encodeToString(AssistantChatResponse.serializer(), fallbackResp))
        }
    }

    // ══════════════════════════════════════════════════════════════════════
    // 动作推断（纯关键词匹配，最多 6 条，去重）
    // ══════════════════════════════════════════════════════════════════════

    internal fun inferActions(message: String): List<AssistantAction> {
        val t = message.trim()
        // 轻量寒暄 → 空列表
        val greetingOnly = Regex(
            """^(你好|您好|嗨|hi|hello|早上好|下午好|晚上好|几点了|今天天气|现在几点)[！!?？。.，,\s]*$""",
            RegexOption.IGNORE_CASE,
        )
        if (greetingOnly.matches(t)) return emptyList()

        val actions = mutableListOf<AssistantAction>()
        if (t.contains("拍照") || t.contains("拍题") || t.contains("搜题"))
            actions += AssistantAction(type = "OPEN_PHOTO_SOLVER", label = "去拍照解析")
        if (t.contains("背诵") || t.contains("默写") || t.contains("背课文"))
            actions += AssistantAction(type = "OPEN_RECITE_CHECK", label = "去背诵检查")
        if (t.contains("错题"))
            actions += AssistantAction(type = "OPEN_WRONGBOOK", label = "查看错题本")
        if (t.contains("计划") && (t.contains("新增") || t.contains("添加") || t.contains("制定")))
            actions += AssistantAction(type = "OPEN_PLAN_ADD", label = "去添加计划")
        if (t.contains("计划") && t.contains("删除"))
            actions += AssistantAction(type = "OPEN_PLAN_DELETE", label = "删除计划")
        if (t.contains("目标日") || t.contains("考试日") || t.contains("倒计时"))
            actions += AssistantAction(type = "OPEN_TARGET_DATE_EDITOR", label = "设置目标日")

        return actions.distinctBy { it.type }.take(6)
    }

    // ══════════════════════════════════════════════════════════════════════
    // 私有辅助
    // ══════════════════════════════════════════════════════════════════════

    private fun resolvePersona(userId: Long, spaceId: Long?): Pair<String, String> {
        if (spaceId == null) return DEFAULT_PERSONA_NAME to DEFAULT_PERSONA_BIO
        return try {
            val row = personas.getOrCreateDefault(userId, spaceId)
            row.assistantName to row.assistantBio
        } catch (e: Exception) {
            logger.warn("Failed to load persona userId=$userId spaceId=$spaceId: ${e.message}")
            DEFAULT_PERSONA_NAME to DEFAULT_PERSONA_BIO
        }
    }

    private fun resolveAndSanitizeHistory(
        userId: Long,
        useStoredHistory: Boolean,
        requestHistory: List<Pair<String, String>>,
    ): List<DeepSeekMessage> {
        val raw: List<Pair<String, String>> = if (useStoredHistory) {
            try {
                val stored = history.findRecentByUser(userId, 10)
                if (stored.isNotEmpty()) stored.map { it.role to it.content } else requestHistory
            } catch (e: Exception) {
                logger.warn("Failed to load stored history for userId=$userId: ${e.message}")
                requestHistory
            }
        } else {
            requestHistory
        }
        return raw.takeLast(8).map { (role, content) ->
            DeepSeekMessage(
                role = if (role.lowercase() == "assistant") "assistant" else "user",
                content = content.replace(Regex("\\s+"), " ").take(420),
            )
        }
    }

    private fun runSingleAgentChat(
        userId: Long,
        message: String,
        personaName: String,
        personaBio: String,
        sanitizedHistory: List<DeepSeekMessage>,
        persistHistory: Boolean,
    ): AssistantChatResponse {
        val reply = try {
            normalizeReply(
                chat.chatText(buildFallbackMessages(personaName, personaBio, message, sanitizedHistory))
            )
        } catch (e: Exception) {
            logger.error("Single-agent fallback also failed for userId=$userId", e)
            FALLBACK_REPLY
        }
        if (persistHistory) {
            runCatching { history.saveTurn(userId, message, reply) }
        }
        return AssistantChatResponse(
            reply = reply,
            fromFallback = true,
            actions = inferActions(message),
            agentsTrace = emptyList(),
        )
    }

    private fun buildAgentsTrace(
        solverMs: Long, reviewerMs: Long, coachMs: Long,
        personaName: String, personaBio: String,
    ): List<AgentTraceItem> = listOf(
        AgentTraceItem(agentName = "解题员", status = "SUCCESS", durationMs = solverMs),
        AgentTraceItem(agentName = "反思员", status = "SUCCESS", durationMs = reviewerMs),
        AgentTraceItem(agentName = "学习教练", status = "SUCCESS", durationMs = coachMs),
        AgentTraceItem(
            agentName = "CustomAssistant", status = "APPLIED",
            summary = "名称=$personaName；人设=$personaBio",
        ),
    )

    // ══════════════════════════════════════════════════════════════════════
    // Prompt builders
    // ══════════════════════════════════════════════════════════════════════

    private fun buildSolverMessages(name: String, bio: String, message: String): List<DeepSeekMessage> {
        val system = buildString {
            append("你是学习助手，当前扮演解题员，输出纯文本。\n")
            append("你需要严格遵循以下自定义助教设定并保持一致：\n")
            append("- 助教名称：$name\n")
            append("- 助教人设：$bio")
        }
        val user = """
你是解题员 Solver。
请围绕用户问题给出简洁可执行的解题思路，输出纯文本。
要求：
1. 提取已知条件与目标；
2. 给出 2~4 步可执行步骤；
3. 不要输出 Markdown。
请在表达风格上体现助教设定：名称=$name，人设=$bio。

用户问题：$message
""".trimIndent()
        return listOf(
            DeepSeekMessage(role = "system", content = system),
            DeepSeekMessage(role = "user", content = user),
        )
    }

    private fun buildReviewerMessages(name: String, bio: String, message: String): List<DeepSeekMessage> {
        val system = buildString {
            append("你是学习助手，当前扮演反思员，输出纯文本。\n")
            append("你需要严格遵循以下自定义助教设定并保持一致：\n")
            append("- 助教名称：$name\n")
            append("- 助教人设：$bio")
        }
        val user = """
你是反思员 Reviewer。
请识别用户问题中最可能的错误点与风险，输出纯文本。
要求：
1. 给出 1~3 条风险提示；
2. 每条尽量简短；
3. 不要输出 Markdown。
请在表达风格上体现助教设定：名称=$name，人设=$bio。

用户问题：$message
""".trimIndent()
        return listOf(
            DeepSeekMessage(role = "system", content = system),
            DeepSeekMessage(role = "user", content = user),
        )
    }

    private fun buildCoachMessages(
        name: String, bio: String, message: String,
        solverAnswer: String, reviewerAnswer: String,
        historyMessages: List<DeepSeekMessage>,
    ): List<DeepSeekMessage> {
        val system = buildString {
            append("你是学习助手，当前扮演学习教练，输出纯文本。\n")
            append("你需要严格遵循以下自定义助教设定并保持一致：\n")
            append("- 助教名称：$name\n")
            append("- 助教人设：$bio")
        }
        val user = """
你是学习教练 Coach，请综合解题员与反思员结论，给学生最终答复。
输出要求：
1. 中文，具体可执行，20~320字；
2. 结构建议：思路 -> 步骤 -> 结论 -> 易错点；
3. 不要输出 Markdown。

原始问题：$message
解题员建议：$solverAnswer
反思员风险：$reviewerAnswer
""".trimIndent()
        return buildList {
            add(DeepSeekMessage(role = "system", content = system))
            addAll(historyMessages)
            add(DeepSeekMessage(role = "user", content = user))
        }
    }

    private fun buildFallbackMessages(
        name: String, bio: String, message: String,
        historyMessages: List<DeepSeekMessage>,
    ): List<DeepSeekMessage> {
        val system = buildString {
            append("你是中小学生学习助教，请用中文回答。\n")
            append("回答必须具体可执行，优先给出步骤，不要空泛鼓励。\n")
            append("如果是学科题目：按\"思路 -> 步骤 -> 结论 -> 易错点\"组织。\n")
            append("如果信息不足：明确缺少信息，并告诉学生下一步需要补充什么。\n")
            append("字数控制在 20~320 字。")
            // 附人设名片（非默认时）
            if (name != DEFAULT_PERSONA_NAME || bio != DEFAULT_PERSONA_BIO) {
                append("\n助教名称：$name\n助教人设：$bio")
            }
        }
        return buildList {
            add(DeepSeekMessage(role = "system", content = system))
            addAll(historyMessages)
            add(DeepSeekMessage(role = "user", content = message))
        }
    }

    // ══════════════════════════════════════════════════════════════════════
    // Reply 规范化
    // ══════════════════════════════════════════════════════════════════════

    private fun normalizeReply(text: String): String =
        text
            .replace(Regex("<think>[\\s\\S]*?</think>", setOf(RegexOption.IGNORE_CASE)), "")
            .replace(Regex("[*#]+"), "")
            .trim()
            .take(520)

    // ══════════════════════════════════════════════════════════════════════
    // SSE JSON builders（单行合法 JSON）
    // ══════════════════════════════════════════════════════════════════════

    private fun buildStartJson(userId: Long): String = buildJsonObject {
        put("event", "start")
        put("stage", "init")
        put("message", "助教协作编排已启动")
        putJsonObject("payload") {
            put("userId", userId)
            put("module", "assistant")
        }
    }.toString()

    private fun buildStageJson(stage: String, message: String): String = buildJsonObject {
        put("event", "stage")
        put("stage", stage)
        put("message", message)
    }.toString()

    private fun buildDeltaJson(content: String, seq: Long, agentId: String, agentName: String): String =
        buildJsonObject {
            put("event", "delta")
            put("stage", "answer")
            put("delta", content)
            putJsonObject("payload") {
                put("channel", "final")
                put("field", "content")
                put("agentId", agentId)
                put("agentName", agentName)
                put("seq", seq)
            }
        }.toString()

    private fun buildErrorJson(message: String, detail: String): String = buildJsonObject {
        put("event", "error")
        put("message", message)
        putJsonObject("error") {
            put("code", "STREAM_ERROR")
            put("message", detail)
        }
    }.toString()
}
