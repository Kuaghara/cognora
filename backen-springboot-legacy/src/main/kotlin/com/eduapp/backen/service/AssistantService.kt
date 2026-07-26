package com.eduapp.backen.service

import com.eduapp.backen.ai.orchestration.AgentInput
import com.eduapp.backen.ai.orchestration.AssistantKoogOrchestrator
import com.eduapp.backen.ai.orchestration.ModelPolicy
import com.eduapp.backen.ai.orchestration.OrchestrationContext
import com.eduapp.backen.ai.orchestration.StreamEnvelopeEvent
import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.request.AssistantHistoryItemRequest
import com.eduapp.backen.dto.response.AssistantAction
import com.eduapp.backen.dto.response.AssistantAgentTrace
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingRequest
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.AssistantHistoryRepository
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.CancellationException

/** AI助学团核心服务，提供同步/流式对话、意图推断、历史管理及多Agent协作入口。 */
@Service
class AssistantService(
    private val userRepository: UserRepository,
    private val deepSeekClient: DeepSeekClient,
    private val aiStreamingGateway: AiStreamingGateway,
    private val assistantKoogOrchestrator: AssistantKoogOrchestrator,
    private val deepSeekProperties: DeepSeekProperties,
    private val learningSpaceService: LearningSpaceService,
    private val spaceAssistantPersonaService: SpaceAssistantPersonaService,
    private val wrongBookRepository: WrongBookRepository,
    private val recommendationRepository: RecommendationRepository,
    private val assistantHistoryRepository: AssistantHistoryRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)
    private val metrics = AssistantMetrics()
    private val historyLimit = 10

    // 同步对话入口，根据配置选择编排器或旧版链路。
    fun chat(request: AssistantChatRequest): AssistantChatResponse {
        val startNanos = System.nanoTime()
        userRepository.ensureUser(request.userId)

        val sanitizedMessage = request.message.trim().take(800)
        val intentActions = inferActionsForMessage(sanitizedMessage)
        val persistHistory = request.persistHistory
        if (sanitizedMessage.isBlank()) {
            val response = AssistantChatResponse(reply = fallbackReplyForReason(FallbackReason.INVALID_INPUT), fromFallback = true)
            recordAndLog(
                request = request,
                durationMs = elapsedMs(startNanos),
                model = deepSeekProperties.judgeModel,
                retryCount = 0,
                fromFallback = true,
                reason = FallbackReason.INVALID_INPUT
            )
            return response
        }

        if (deepSeekProperties.apiKey.isBlank()) {
            val response = respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = fallbackReplyForReason(FallbackReason.AUTH),
                fromFallback = true,
                actions = intentActions,
                persistHistory = persistHistory
            )
            recordAndLog(
                request = request,
                durationMs = elapsedMs(startNanos),
                model = deepSeekProperties.judgeModel,
                retryCount = 0,
                fromFallback = true,
                reason = FallbackReason.AUTH
            )
            return response
        }

        val history = loadPromptHistory(
            userId = request.userId,
            requestHistory = request.history,
            useStoredHistory = request.useStoredHistory
        )
        val context = buildLearningContext(request.userId, sanitizedMessage)
        val personaProfile = resolvePersonaProfile(request.userId)
        val systemPrompt = buildAssistantSystemPromptText(personaProfile)
        val userPrompt = buildAssistantUserPromptText(history, sanitizedMessage, context)

        if (deepSeekProperties.enableKoogOrchestrator) {
            return runCatching {
                val orchestrationResult = assistantKoogOrchestrator.runSync(
                    context = buildOrchestrationContext(
                        userId = request.userId,
                        streamEnabled = false,
                        personaProfile = personaProfile
                    ),
                    input = AgentInput(
                        module = "assistant",
                        systemPrompt = systemPrompt,
                        userPrompt = userPrompt,
                        metadata = mapOf(
                            "messageLength" to sanitizedMessage.length,
                            "rawMessage" to sanitizedMessage
                        )
                    )
                )

                val normalized = normalizeAssistantReply(orchestrationResult.output.answer, sanitizedMessage)
                if (isLowQualityAssistantReply(normalized)) {
                    val response = respondAndPersist(
                        userId = request.userId,
                        userMessage = sanitizedMessage,
                        reply = fallbackReplyForReason(FallbackReason.LOW_QUALITY),
                        fromFallback = true,
                        actions = mergeAssistantActions(mapAssistantActions(orchestrationResult.actions), intentActions),
                        agentsTrace = appendPersonaTrace(
                            traces = mapAssistantTrace(orchestrationResult.agentsTrace),
                            persona = personaProfile
                        ),
                        persistHistory = persistHistory
                    )
                    recordAndLog(
                        request = request,
                        durationMs = orchestrationResult.totalMs,
                        model = orchestrationResult.usedModel,
                        retryCount = orchestrationResult.retryCount,
                        fromFallback = true,
                        reason = FallbackReason.LOW_QUALITY
                    )
                    response
                } else {
                    val response = respondAndPersist(
                        userId = request.userId,
                        userMessage = sanitizedMessage,
                        reply = normalized,
                        fromFallback = orchestrationResult.fallbackOccurred,
                        actions = mergeAssistantActions(mapAssistantActions(orchestrationResult.actions), intentActions),
                        agentsTrace = appendPersonaTrace(
                            traces = mapAssistantTrace(orchestrationResult.agentsTrace),
                            persona = personaProfile
                        ),
                        persistHistory = persistHistory
                    )
                    recordAndLog(
                        request = request,
                        durationMs = orchestrationResult.totalMs,
                        model = orchestrationResult.usedModel,
                        retryCount = orchestrationResult.retryCount,
                        fromFallback = false,
                        reason = null
                    )
                    response
                }
            }.getOrElse { error ->
                val reason = fallbackReasonFromError(error)
                val response = respondAndPersist(
                    userId = request.userId,
                    userMessage = sanitizedMessage,
                    reply = fallbackReplyForReason(reason),
                    fromFallback = true,
                    actions = intentActions,
                    agentsTrace = appendPersonaTrace(
                        traces = listOf(
                        AssistantAgentTrace(
                            agent = "Coordinator",
                            status = "FAILED",
                            message = error.message ?: error.javaClass.simpleName
                        )
                        ),
                        persona = personaProfile
                    ),
                    persistHistory = persistHistory
                )
                recordAndLog(
                    request = request,
                    durationMs = elapsedMs(startNanos),
                    model = deepSeekProperties.assistantPrimaryModel.ifBlank { deepSeekProperties.judgeModel },
                    retryCount = 0,
                    fromFallback = true,
                    reason = reason
                )
                response
            }
        }

        val messages = buildMessages(history, sanitizedMessage, context, personaProfile)
        val result = deepSeekClient.chatTextWithMeta(messages)
        return toSyncResponse(
            request = request,
            sanitizedMessage = sanitizedMessage,
            result = result,
            actions = intentActions,
            persistHistory = persistHistory
        )
    }

    // 获取用户最近的对话历史记录。
    fun getHistory(userId: Long): List<AssistantHistoryItemResponse> {
        userRepository.ensureUser(userId)
        return assistantHistoryRepository.findRecentByUser(userId, historyLimit)
            .map { row ->
                AssistantHistoryItemResponse(
                    role = row.role,
                    content = row.content
                )
            }
    }

    // 流式对话入口，支持编排器流式与旧版流式双链路。
    fun chatStream(
        request: AssistantChatRequest,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ): AssistantChatResponse {
        if (isCancelled()) throw CancellationException("client disconnected")
        userRepository.ensureUser(request.userId)

        val sanitizedMessage = request.message.trim().take(800)
        val intentActions = inferActionsForMessage(sanitizedMessage)
        if (sanitizedMessage.isBlank()) {
            return AssistantChatResponse(reply = fallbackReplyForReason(FallbackReason.INVALID_INPUT), fromFallback = true)
        }

        if (deepSeekProperties.apiKey.isBlank()) {
            return respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = fallbackReplyForReason(FallbackReason.AUTH),
                fromFallback = true,
                actions = intentActions,
                persistHistory = request.persistHistory
            )
        }

        return if (deepSeekProperties.enableKoogOrchestrator) {
            val eventState = StreamEventState()
            chatStreamWithEnvelope(
                request = request,
                emit = { event ->
                    eventState.lastSeq = maxOf(eventState.lastSeq, event.seq)
                    if (event.eventName == "delta") {
                        val field = ((event.payload as? Map<*, *>)?.get("field") as? String) ?: "content"
                        val text = event.delta.orEmpty()
                        if (text.isNotBlank()) onDelta(field, text)
                    }
                },
                isCancelled = isCancelled,
                initialState = eventState,
                userMessage = sanitizedMessage,
                intentActions = intentActions
            )
        } else {
            runLegacyStream(
                request = request,
                sanitizedMessage = sanitizedMessage,
                onDelta = onDelta,
                isCancelled = isCancelled,
                actions = intentActions
            )
        }
    }

    // 带事件封装的流式对话，直接发射StreamEnvelopeEvent。
    fun chatStreamWithEnvelope(
        request: AssistantChatRequest,
        emit: (StreamEnvelopeEvent) -> Unit,
        isCancelled: () -> Boolean
    ): AssistantChatResponse {
        val sanitizedMessage = request.message.trim().take(800)
        val intentActions = inferActionsForMessage(sanitizedMessage)
        val state = StreamEventState()
        return chatStreamWithEnvelope(
            request = request,
            emit = emit,
            isCancelled = isCancelled,
            initialState = state,
            userMessage = sanitizedMessage,
            intentActions = intentActions
        )
    }

    private fun chatStreamWithEnvelope(
        request: AssistantChatRequest,
        emit: (StreamEnvelopeEvent) -> Unit,
        isCancelled: () -> Boolean,
        initialState: StreamEventState,
        userMessage: String,
        intentActions: List<AssistantAction>
    ): AssistantChatResponse {
        if (isCancelled()) throw CancellationException("client disconnected")
        userRepository.ensureUser(request.userId)

        if (userMessage.isBlank()) {
            emit(
                StreamEnvelopeEvent.start(
                    seq = initialState.nextSeq(),
                    stage = "validate_input",
                    message = "输入校验失败",
                    payload = mapOf("requestId" to RequestIdContext.get(), "userId" to request.userId)
                )
            )
            val fallback = fallbackReplyForReason(FallbackReason.INVALID_INPUT)
            emit(
                StreamEnvelopeEvent.delta(
                    seq = initialState.nextSeq(),
                    stage = "fallback",
                    delta = fallback,
                    payload = mapOf("field" to "content", "text" to fallback)
                )
            )
            return AssistantChatResponse(reply = fallback, fromFallback = true)
        }

        if (deepSeekProperties.apiKey.isBlank()) {
            emit(
                StreamEnvelopeEvent.start(
                    seq = initialState.nextSeq(),
                    stage = "auth_check",
                    message = "模型服务未配置",
                    payload = mapOf("requestId" to RequestIdContext.get(), "userId" to request.userId)
                )
            )
            val fallback = fallbackReplyForReason(FallbackReason.AUTH)
            emit(
                StreamEnvelopeEvent.delta(
                    seq = initialState.nextSeq(),
                    stage = "fallback",
                    delta = fallback,
                    payload = mapOf("field" to "content", "text" to fallback)
                )
            )
            return respondAndPersist(
                userId = request.userId,
                userMessage = userMessage,
                reply = fallback,
                fromFallback = true,
                actions = intentActions
            )
        }

        val history = loadPromptHistory(
            userId = request.userId,
            requestHistory = request.history,
            useStoredHistory = request.useStoredHistory
        )
        val context = buildLearningContext(request.userId, userMessage)
        val personaProfile = resolvePersonaProfile(request.userId)
        val systemPrompt = buildAssistantSystemPromptText(personaProfile)
        val userPrompt = buildAssistantUserPromptText(history, userMessage, context)

        return runCatching {
            val streamResult = assistantKoogOrchestrator.runStream(
                context = buildOrchestrationContext(
                    userId = request.userId,
                    streamEnabled = true,
                    personaProfile = personaProfile
                ),
                input = AgentInput(
                    module = "assistant",
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    metadata = mapOf(
                        "messageLength" to userMessage.length,
                        "rawMessage" to userMessage
                    )
                ),
                emit = { event ->
                    initialState.lastSeq = maxOf(initialState.lastSeq, event.seq)
                    emit(event)
                },
                isCancelled = isCancelled
            )
            val normalized = normalizeAssistantReply(streamResult.output.answer, userMessage)
            val response = if (isLowQualityAssistantReply(normalized)) {
                val fallback = fallbackReplyForReason(FallbackReason.LOW_QUALITY)
                emit(
                    StreamEnvelopeEvent.stage(
                        seq = initialState.nextSeq(),
                        stage = "fallback_quality",
                        message = "回复质量不稳定，切换兜底文案"
                    )
                )
                emit(
                    StreamEnvelopeEvent.delta(
                        seq = initialState.nextSeq(),
                        stage = "fallback",
                        delta = fallback,
                        payload = mapOf("field" to "content", "text" to fallback)
                    )
                )
                respondAndPersist(
                    userId = request.userId,
                    userMessage = userMessage,
                    reply = fallback,
                    fromFallback = true,
                    actions = mergeAssistantActions(mapAssistantActions(streamResult.actions), intentActions),
                    agentsTrace = appendPersonaTrace(
                        traces = mapAssistantTrace(streamResult.agentsTrace),
                        persona = personaProfile
                    ),
                    persistHistory = request.persistHistory
                )
            } else {
                respondAndPersist(
                    userId = request.userId,
                    userMessage = userMessage,
                    reply = normalized,
                    fromFallback = streamResult.fallbackOccurred,
                    actions = mergeAssistantActions(mapAssistantActions(streamResult.actions), intentActions),
                    agentsTrace = appendPersonaTrace(
                        traces = mapAssistantTrace(streamResult.agentsTrace),
                        persona = personaProfile
                    ),
                    persistHistory = request.persistHistory
                )
            }
            log.info(
                "assistant_stream_core requestId={} userId={} model={} fallback={} firstTokenMs={} totalMs={}",
                RequestIdContext.get(),
                request.userId,
                streamResult.usedModel,
                streamResult.fallbackOccurred,
                streamResult.firstTokenMs ?: -1,
                streamResult.totalMs
            )
            response
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            log.warn(
                "assistant_stream_failed requestId={} userId={} errorType={} message={}",
                RequestIdContext.get(),
                request.userId,
                ex.javaClass.simpleName,
                ex.message
            )
            val fallbackReason = fallbackReasonFromError(ex)
            val fallbackText = fallbackReplyForReason(fallbackReason)
            emit(
                StreamEnvelopeEvent.stage(
                    seq = initialState.nextSeq(),
                    stage = "fallback_error",
                    message = "模型调用异常，切换兜底文案"
                )
            )
            emit(
                StreamEnvelopeEvent.delta(
                    seq = initialState.nextSeq(),
                    stage = "fallback",
                    delta = fallbackText,
                    payload = mapOf("field" to "content", "text" to fallbackText)
                )
            )
            respondAndPersist(
                userId = request.userId,
                userMessage = userMessage,
                reply = fallbackText,
                fromFallback = true,
                actions = intentActions,
                agentsTrace = appendPersonaTrace(
                    traces = listOf(
                    AssistantAgentTrace(
                        agent = "Coordinator",
                        status = "FAILED",
                        message = ex.message ?: ex.javaClass.simpleName
                    )
                    ),
                    persona = personaProfile
                ),
                persistHistory = request.persistHistory
            )
        }
    }

    private fun runLegacyStream(
        request: AssistantChatRequest,
        sanitizedMessage: String,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean,
        actions: List<AssistantAction>
    ): AssistantChatResponse {
        val history = loadPromptHistory(
            userId = request.userId,
            requestHistory = request.history,
            useStoredHistory = request.useStoredHistory
        )
        val context = buildLearningContext(request.userId, sanitizedMessage)
        val personaProfile = resolvePersonaProfile(request.userId)
        val systemPrompt = buildAssistantSystemPromptText(personaProfile)
        val userPrompt = buildAssistantUserPromptText(history, sanitizedMessage, context)
        val streamModel = deepSeekProperties.streamModel.ifBlank { deepSeekProperties.judgeModel }
        val startNanos = System.nanoTime()
        return runCatching {
            val streamResult = aiStreamingGateway.streamText(
                request = AiStreamingRequest(
                    systemPrompt = systemPrompt,
                    userPrompt = userPrompt,
                    model = streamModel,
                    thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                    includeReasoning = deepSeekProperties.streamExposeReasoning
                ),
                onChunk = { chunk ->
                    if (isCancelled()) throw CancellationException("client disconnected")
                    chunk.content?.takeIf { it.isNotBlank() }?.let { onDelta("content", it) }
                    if (deepSeekProperties.streamExposeReasoning) {
                        chunk.reasoning?.takeIf { it.isNotBlank() }?.let { onDelta("reasoning", it) }
                    }
                },
                isCancelled = isCancelled
            )

            val normalized = normalizeAssistantReply(streamResult.content, sanitizedMessage)
            if (isLowQualityAssistantReply(normalized)) {
                respondAndPersist(
                    userId = request.userId,
                    userMessage = sanitizedMessage,
                    reply = fallbackReplyForReason(FallbackReason.LOW_QUALITY),
                    fromFallback = true,
                    actions = actions,
                    persistHistory = request.persistHistory
                )
            } else {
                log.info(
                    "assistant_token_stream requestId={} userId={} model={} firstDeltaMs={} totalMs={} retryCount={}",
                    RequestIdContext.get(),
                    request.userId,
                    streamResult.model,
                    streamResult.firstDeltaMs ?: -1,
                    streamResult.totalMs,
                    streamResult.retryCount
                )
            respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = normalized,
                fromFallback = false,
                actions = actions,
                agentsTrace = appendPersonaTrace(
                    traces = emptyList(),
                    persona = personaProfile
                ),
                persistHistory = request.persistHistory
            )
            }
        }.getOrElse { ex ->
            log.warn(
                "assistant_stream_failed requestId={} userId={} errorType={} message={}",
                RequestIdContext.get(),
                request.userId,
                ex.javaClass.simpleName,
                ex.message
            )
            val fallbackReason = fallbackReasonFromError(ex)
            val fallbackText = fallbackReplyForReason(fallbackReason)
            runCatching {
                emitInChunks(fallbackText, onDelta, isCancelled, field = "content")
            }.onFailure {
                if (it is CancellationException) throw it
            }
            respondAndPersist(
                userId = request.userId,
                userMessage = sanitizedMessage,
                reply = fallbackText,
                fromFallback = true,
                actions = actions,
                agentsTrace = appendPersonaTrace(
                    traces = listOf(
                        AssistantAgentTrace(
                            agent = "Coordinator",
                            status = "FALLBACK",
                            message = "旧版流式链路兜底"
                        )
                    ),
                    persona = personaProfile
                ),
                persistHistory = request.persistHistory
            )
        }.also { response ->
            log.info(
                "assistant_stream_core requestId={} userId={} model={} totalMs={} fromFallback={} exposeReasoning={}",
                RequestIdContext.get(),
                request.userId,
                streamModel,
                elapsedMs(startNanos),
                response.fromFallback,
                deepSeekProperties.streamExposeReasoning
            )
        }
    }

    private fun toSyncResponse(
        request: AssistantChatRequest,
        sanitizedMessage: String,
        result: DeepSeekCallResult,
        actions: List<AssistantAction>,
        persistHistory: Boolean
    ): AssistantChatResponse =
        assistantToSyncResponse(
            requestUserId = request.userId,
            result = result,
            actions = actions,
            normalizeReply = { reply -> normalizeAssistantReply(reply, sanitizedMessage) },
            isLowQualityReply = ::isLowQualityAssistantReply,
            fallbackReplyForReason = ::fallbackReplyForReason,
            fallbackReasonFromResult = ::fallbackReasonFromResult,
            respondAndPersist = { reply, fromFallback, resolvedActions ->
                respondAndPersist(
                    userId = request.userId,
                    userMessage = sanitizedMessage,
                    reply = reply,
                    fromFallback = fromFallback,
                    actions = resolvedActions,
                    persistHistory = persistHistory
                )
            },
            recordAndLog = { durationMs, model, retryCount, fromFallback, reason, deepSeekResult ->
                recordAndLog(
                    request = request,
                    durationMs = durationMs,
                    model = model,
                    retryCount = retryCount,
                    fromFallback = fromFallback,
                    reason = reason,
                    deepSeekResult = deepSeekResult
                )
            }
        )

    private fun buildOrchestrationContext(
        userId: Long,
        streamEnabled: Boolean,
        personaProfile: AssistantPersonaProfile
    ): OrchestrationContext =
        assistantBuildOrchestrationContext(
            userId = userId,
            streamEnabled = streamEnabled,
            personaProfile = personaProfile,
            learningSpaceService = learningSpaceService,
            deepSeekProperties = deepSeekProperties
        )

    private fun loadPromptHistory(
        userId: Long,
        requestHistory: List<AssistantHistoryItemRequest>,
        useStoredHistory: Boolean = true
    ): List<AssistantHistoryItemRequest> =
        assistantLoadPromptHistory(
            userId = userId,
            requestHistory = requestHistory,
            historyLimit = historyLimit,
            assistantHistoryRepository = assistantHistoryRepository,
            useStoredHistory = useStoredHistory
        )

    private fun buildMessages(
        history: List<AssistantHistoryItemRequest>,
        message: String,
        context: String,
        personaProfile: AssistantPersonaProfile
    ): List<DeepSeekMessage> =
        assistantBuildMessages(
            history = history,
            message = message,
            context = context,
            personaProfile = personaProfile
        )

    private fun resolvePersonaProfile(userId: Long): AssistantPersonaProfile =
        assistantResolvePersonaProfile(
            userId = userId,
            learningSpaceService = learningSpaceService,
            spaceAssistantPersonaService = spaceAssistantPersonaService
        )

    private fun buildLearningContext(userId: Long, userMessage: String): String =
        assistantBuildLearningContext(
            userId = userId,
            userMessage = userMessage,
            learningSpaceService = learningSpaceService,
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository
        )

    private fun respondAndPersist(
        userId: Long,
        userMessage: String,
        reply: String,
        fromFallback: Boolean,
        actions: List<AssistantAction> = emptyList(),
        agentsTrace: List<AssistantAgentTrace> = emptyList(),
        persistHistory: Boolean = true
    ): AssistantChatResponse =
        assistantRespondAndPersist(
            userId = userId,
            userMessage = userMessage,
            reply = reply,
            fromFallback = fromFallback,
            actions = actions,
            agentsTrace = agentsTrace,
            assistantHistoryRepository = assistantHistoryRepository,
            historyLimit = historyLimit,
            inferActionsForMessage = ::inferActionsForMessage,
            log = log,
            persistHistory = persistHistory
        )
    // 基于用户消息推断触发动作列表。
    fun inferActionsForMessage(message: String): List<AssistantAction> =
        assistantInferActionsForMessage(message)

    private fun recordAndLog(
        request: AssistantChatRequest,
        durationMs: Long,
        model: String,
        retryCount: Int,
        fromFallback: Boolean,
        reason: FallbackReason?,
        deepSeekResult: DeepSeekCallResult? = null
    ) {
        assistantRecordAndLog(
            requestUserId = request.userId,
            durationMs = durationMs,
            model = model,
            retryCount = retryCount,
            fromFallback = fromFallback,
            reason = reason,
            deepSeekResult = deepSeekResult,
            metrics = metrics,
            log = log
        )
    }

    private fun elapsedMs(startNanos: Long): Long = assistantElapsedMs(startNanos)
}
