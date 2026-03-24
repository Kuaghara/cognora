package com.eduapp.backen.ai.orchestration

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingRequest
import com.eduapp.backen.integration.ai.AiStreamingResult
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekErrorType
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.service.LearningSpaceService
import com.eduapp.backen.service.PlanService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * A2A 助教团（一期）：
 * - Coordinator 负责路由、并发、超时与汇总
 * - Solver / Reviewer / Coach 三角色协同
 * - 任一角色失败自动降级到单 Agent 链路
 */
@Component
class AssistantKoogOrchestrator(
    private val deepSeekClient: DeepSeekClient,
    private val aiStreamingGateway: AiStreamingGateway,
    private val deepSeekProperties: DeepSeekProperties,
    private val planService: PlanService,
    private val learningSpaceService: LearningSpaceService,
    private val wrongBookRepository: WrongBookRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun runSync(
        context: OrchestrationContext,
        input: AgentInput
    ): AssistantOrchestrationResult {
        return if (context.modelPolicy.enableA2A) {
            runA2ASync(context, input)
        } else {
            runSingleAgentSync(context, input)
        }
    }

    fun runStream(
        context: OrchestrationContext,
        input: AgentInput,
        emit: (StreamEnvelopeEvent) -> Unit,
        isCancelled: () -> Boolean
    ): AssistantOrchestrationResult {
        val seq = EventSequence()
        emit(
            StreamEnvelopeEvent.start(
                seq = seq.next(),
                stage = "init",
                message = "assistant orchestration started",
                payload = mapOf(
                    "requestId" to context.requestId,
                    "traceId" to context.traceId,
                    "userId" to context.userId,
                    "spaceId" to context.spaceId,
                    "module" to input.module
                )
            )
        )

        return if (context.modelPolicy.enableA2A) {
            runA2AStream(context, input, emit, isCancelled, seq)
        } else {
            val coachAgentName = resolveCoachAgentName(context)
            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "single_agent_mode",
                    message = "A2A disabled, fallback to single agent"
                )
            )
            runSingleAgentStream(
                context = context,
                input = input,
                emitDelta = { text, field ->
                    emit(
                        StreamEnvelopeEvent.delta(
                            seq = seq.next(),
                            stage = "answer",
                            delta = text,
                            payload = mapOf(
                                "channel" to "final",
                                "field" to field,
                                "agentId" to "coach",
                                "agentName" to coachAgentName,
                                "text" to text,
                                "stage" to "answer"
                            )
                        )
                    )
                },
                isCancelled = isCancelled,
                actions = resolveActions(extractIntentText(input)),
                traces = mutableListOf<AgentExecutionTrace>().apply {
                    add(
                        AgentExecutionTrace(
                            agent = ROLE_COORDINATOR,
                            status = "DISABLED",
                            model = null,
                            durationMs = 0,
                            message = "A2A disabled"
                        )
                    )
                    addAll(invokeToolsIfNeeded(context, extractIntentText(input)))
                }
            )
        }
    }

    private fun runA2ASync(
        context: OrchestrationContext,
        input: AgentInput
    ): AssistantOrchestrationResult {
        val startNanos = System.nanoTime()
        val actions = resolveActions(extractIntentText(input))
        val traces = mutableListOf<AgentExecutionTrace>()
        traces += invokeToolsIfNeeded(context, extractIntentText(input))
        val inputWithTools = attachToolContext(input, traces)

        val routeStart = System.nanoTime()
        traces += AgentExecutionTrace(
            agent = ROLE_COORDINATOR,
            status = "ROUTED",
            model = null,
            durationMs = elapsedMs(routeStart),
            message = "routed to solver+reviewer"
        )

        return runCatching {
            val roleTimeoutMs = computeRoleTimeoutMs(context)
            val solverFuture = CompletableFuture.supplyAsync {
                runCatching { runSolver(context, inputWithTools) }
                    .getOrElse { error ->
                        RoleExecution(
                            output = AgentOutput(answer = ""),
                            trace = AgentExecutionTrace(
                                agent = ROLE_SOLVER,
                                status = "FAILED",
                                model = context.modelPolicy.assistantPrimaryModel,
                                durationMs = 0,
                                message = error.message ?: error.javaClass.simpleName
                            ),
                            fallbackUsed = false
                        )
                    }
            }
            val reviewerFuture = CompletableFuture.supplyAsync {
                runCatching { runReviewer(context, inputWithTools) }
                    .getOrElse { error ->
                        RoleExecution(
                            output = AgentOutput(answer = ""),
                            trace = AgentExecutionTrace(
                                agent = ROLE_REVIEWER,
                                status = "FAILED",
                                model = context.modelPolicy.assistantPrimaryModel,
                                durationMs = 0,
                                message = error.message ?: error.javaClass.simpleName
                            ),
                            fallbackUsed = false
                        )
                    }
            }

            val solver = solverFuture.get(roleTimeoutMs, TimeUnit.MILLISECONDS)
            val reviewer = reviewerFuture.get(roleTimeoutMs, TimeUnit.MILLISECONDS)
            traces += solver.trace
            traces += reviewer.trace
            if (solver.trace.status != "SUCCESS" || reviewer.trace.status != "SUCCESS") {
                throw IllegalStateException("A2A role failed before coach")
            }

            val coach = runCoachSync(context, inputWithTools, solver.output, reviewer.output)
            traces += coach.trace

            val mergedOutput = AgentOutput(
                answer = coach.output.answer,
                evidence = mergeEvidence(solver.output.evidence, reviewer.output.evidence),
                risks = reviewer.output.risks,
                nextAction = actions.firstOrNull()?.type
            )
            finalizeDeferredPlanCreate(
                context = context,
                userPrompt = extractIntentText(input),
                assistantAnswer = coach.output.answer,
                traces = traces
            )

            val totalMs = elapsedMs(startNanos)
            log.info(
                "assistant_a2a_sync requestId={} model={} fallback={} firstTokenMs={} totalMs={}",
                context.requestId,
                coach.trace.model ?: context.modelPolicy.assistantPrimaryModel,
                coach.fallbackUsed,
                -1,
                totalMs
            )

            AssistantOrchestrationResult(
                output = mergedOutput,
                usedModel = coach.trace.model ?: context.modelPolicy.assistantPrimaryModel,
                fallbackOccurred = coach.fallbackUsed,
                retryCount = 0,
                firstTokenMs = null,
                totalMs = totalMs,
                actions = actions,
                agentsTrace = traces
            )
        }.getOrElse { ex ->
            traces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "FAILED",
                model = null,
                durationMs = elapsedMs(startNanos),
                message = ex.message ?: ex.javaClass.simpleName
            )
            val fallback = runSingleAgentSync(
                context = context,
                input = inputWithTools,
                actions = actions,
                traces = traces,
                forceFallbackFlag = true,
                fallbackMessage = "A2A degraded: ${ex.javaClass.simpleName}"
            )
            log.warn(
                "assistant_a2a_sync_degraded requestId={} reason={} model={} fallback={} totalMs={}",
                context.requestId,
                ex.javaClass.simpleName,
                fallback.usedModel,
                fallback.fallbackOccurred,
                fallback.totalMs
            )
            fallback
        }
    }

    private fun runA2AStream(
        context: OrchestrationContext,
        input: AgentInput,
        emit: (StreamEnvelopeEvent) -> Unit,
        isCancelled: () -> Boolean,
        seq: EventSequence
    ): AssistantOrchestrationResult {
        val startNanos = System.nanoTime()
        val intentText = extractIntentText(input)
        val actions = resolveActions(intentText)
        val traces = mutableListOf<AgentExecutionTrace>()

        emit(
            StreamEnvelopeEvent.stage(
                seq = seq.next(),
                stage = "coordinator_route",
                message = "routing to solver/reviewer",
                payload = mapOf("actionCount" to actions.size)
            )
        )
        emitAgentDelta(
            emit = emit,
            seq = seq,
            stage = "coordinator_route",
            agentId = "coordinator",
            agentName = "协调员",
            text = "已路由到解题员与反思员，开始流式分析。"
        )
        resolvePersonaSlot(context)?.let { persona ->
            emitAgentDelta(
                emit = emit,
                seq = seq,
                stage = "coordinator_route",
                agentId = "custom_persona",
                agentName = persona.assistantName,
                text = "我将按设定人设参与本轮协作：${persona.assistantBio}"
            )
        }

        val toolTraces = invokeToolsIfNeeded(context, intentText)
        traces += toolTraces
        val inputWithTools = attachToolContext(input, toolTraces)
        if (toolTraces.isNotEmpty()) {
            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "tool_invocations",
                    message = "tools prepared",
                    payload = mapOf("tools" to toolTraces.map { it.agent })
                )
            )
        }

        return runCatching {
            checkDeadline(context)
            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "solver_stream",
                    message = "solver streaming started"
                )
            )
            val solver = runCatching {
                runSolverStream(
                    context = context,
                    input = inputWithTools,
                    emit = emit,
                    seq = seq,
                    isCancelled = isCancelled
                )
            }.getOrElse { error ->
                traces += AgentExecutionTrace(
                    agent = ROLE_SOLVER,
                    status = "FAILED",
                    model = context.modelPolicy.assistantPrimaryModel,
                    durationMs = 0,
                    message = error.message ?: error.javaClass.simpleName
                )
                throw error
            }
            traces += solver.trace

            checkDeadline(context)
            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "reviewer_stream",
                    message = "reviewer streaming started"
                )
            )
            val reviewer = runCatching {
                runReviewerStream(
                    context = context,
                    input = inputWithTools,
                    emit = emit,
                    seq = seq,
                    isCancelled = isCancelled
                )
            }.getOrElse { error ->
                traces += AgentExecutionTrace(
                    agent = ROLE_REVIEWER,
                    status = "FAILED",
                    model = context.modelPolicy.assistantPrimaryModel,
                    durationMs = 0,
                    message = error.message ?: error.javaClass.simpleName
                )
                throw error
            }
            traces += reviewer.trace

            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "coach_stream",
                    message = "coach is generating final answer"
                )
            )

            val coachStream = runCoachStream(
                context = context,
                input = inputWithTools,
                solver = solver.output,
                reviewer = reviewer.output,
                emitDelta = { text, field ->
                    val coachAgentName = resolveCoachAgentName(context)
                    emit(
                        StreamEnvelopeEvent.delta(
                            seq = seq.next(),
                            stage = "answer",
                            delta = text,
                            payload = mapOf(
                                "channel" to "final",
                                "field" to field,
                                "agentId" to "coach",
                                "agentName" to coachAgentName,
                                "text" to text,
                                "stage" to "answer"
                            )
                        )
                    )
                },
                isCancelled = isCancelled
            )
            traces += coachStream.trace

            val output = AgentOutput(
                answer = coachStream.content,
                evidence = mergeEvidence(solver.output.evidence, reviewer.output.evidence),
                risks = reviewer.output.risks,
                nextAction = actions.firstOrNull()?.type
            )
            finalizeDeferredPlanCreate(
                context = context,
                userPrompt = intentText,
                assistantAnswer = coachStream.content,
                traces = traces
            )
            val totalMs = elapsedMs(startNanos)
            log.info(
                "assistant_a2a_stream requestId={} model={} fallback={} firstTokenMs={} totalMs={}",
                context.requestId,
                coachStream.trace.model ?: context.modelPolicy.assistantPrimaryModel,
                coachStream.fallbackUsed,
                coachStream.firstTokenMs ?: -1,
                totalMs
            )

            AssistantOrchestrationResult(
                output = output,
                usedModel = coachStream.trace.model ?: context.modelPolicy.assistantPrimaryModel,
                fallbackOccurred = coachStream.fallbackUsed,
                retryCount = coachStream.retryCount,
                firstTokenMs = coachStream.firstTokenMs,
                totalMs = totalMs,
                actions = actions,
                agentsTrace = traces
            )
        }.getOrElse { ex ->
            if (ex is CancellationException) throw ex
            traces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "FAILED",
                model = null,
                durationMs = elapsedMs(startNanos),
                message = ex.message ?: ex.javaClass.simpleName
            )

            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "degrade_single_agent",
                    message = "A2A degraded to single-agent chain"
                )
            )

            val fallback = runSingleAgentStream(
                context = context,
                input = inputWithTools,
                emitDelta = { text, field ->
                    val coachAgentName = resolveCoachAgentName(context)
                    emit(
                        StreamEnvelopeEvent.delta(
                            seq = seq.next(),
                            stage = "answer",
                            delta = text,
                            payload = mapOf(
                                "channel" to "final",
                                "field" to field,
                                "agentId" to "coach",
                                "agentName" to coachAgentName,
                                "text" to text,
                                "stage" to "answer"
                            )
                        )
                    )
                },
                isCancelled = isCancelled,
                actions = actions,
                traces = traces,
                forceFallbackFlag = true,
                fallbackMessage = "A2A degraded: ${ex.javaClass.simpleName}"
            )
            log.warn(
                "assistant_a2a_stream_degraded requestId={} reason={} model={} fallback={} totalMs={}",
                context.requestId,
                ex.javaClass.simpleName,
                fallback.usedModel,
                fallback.fallbackOccurred,
                fallback.totalMs
            )
            fallback
        }
    }

    private fun runSolver(context: OrchestrationContext, input: AgentInput): RoleExecution {
        val started = System.nanoTime()
        val personaGuidance = buildRolePersonaGuidance(context)
        val prompt = """
            你是解题员 Solver。
            请围绕用户问题给出简洁可执行的解题思路，输出纯文本。
            要求：
            1. 提取已知条件与目标；
            2. 给出 2~4 步可执行步骤；
            3. 不要输出 Markdown。
            $personaGuidance

            用户问题：${input.userPrompt}
        """.trimIndent()

        val answer = callTextWithPrimaryModel(
            context = context,
            prompt = prompt,
            systemPrompt = buildRoleSystemPrompt(context, "解题员")
        )
        val trace = AgentExecutionTrace(
            agent = ROLE_SOLVER,
            status = "SUCCESS",
            model = context.modelPolicy.assistantPrimaryModel,
            durationMs = elapsedMs(started),
            message = "solver completed"
        )
        return RoleExecution(
            output = AgentOutput(
                answer = answer,
                evidence = answer.lineSequence().take(2).map { it.trim() }.filter { it.isNotBlank() }.toList()
            ),
            trace = trace,
            fallbackUsed = false
        )
    }

    private fun runReviewer(context: OrchestrationContext, input: AgentInput): RoleExecution {
        val started = System.nanoTime()
        val personaGuidance = buildRolePersonaGuidance(context)
        val prompt = """
            你是反思员 Reviewer。
            请识别用户问题中最可能的错误点与风险，输出纯文本。
            要求：
            1. 给出 1~3 条风险提示；
            2. 每条尽量简短；
            3. 不要输出 Markdown。
            $personaGuidance

            用户问题：${input.userPrompt}
        """.trimIndent()

        val answer = callTextWithPrimaryModel(
            context = context,
            prompt = prompt,
            systemPrompt = buildRoleSystemPrompt(context, "反思员")
        )
        val risks = extractRisks(answer)
        val trace = AgentExecutionTrace(
            agent = ROLE_REVIEWER,
            status = "SUCCESS",
            model = context.modelPolicy.assistantPrimaryModel,
            durationMs = elapsedMs(started),
            message = "reviewer completed"
        )
        return RoleExecution(
            output = AgentOutput(
                answer = answer,
                evidence = answer.lineSequence().take(1).map { it.trim() }.filter { it.isNotBlank() }.toList(),
                risks = risks
            ),
            trace = trace,
            fallbackUsed = false
        )
    }

    private fun runSolverStream(
        context: OrchestrationContext,
        input: AgentInput,
        emit: (StreamEnvelopeEvent) -> Unit,
        seq: EventSequence,
        isCancelled: () -> Boolean
    ): RoleExecution {
        val personaGuidance = buildRolePersonaGuidance(context)
        val prompt = """
            你是解题员 Solver。
            请围绕用户问题给出简洁可执行的解题思路，输出纯文本。
            要求：
            1. 提取已知条件与目标；
            2. 给出 2~4 步可执行步骤；
            3. 不要输出 Markdown。
            $personaGuidance

            用户问题：${input.userPrompt}
        """.trimIndent()
        return streamRoleAgent(
            context = context,
            stage = "solver_stream",
            agentId = "solver",
            agentName = "解题员",
            role = ROLE_SOLVER,
            prompt = prompt,
            emit = emit,
            seq = seq,
            isCancelled = isCancelled
        )
    }

    private fun runReviewerStream(
        context: OrchestrationContext,
        input: AgentInput,
        emit: (StreamEnvelopeEvent) -> Unit,
        seq: EventSequence,
        isCancelled: () -> Boolean
    ): RoleExecution {
        val personaGuidance = buildRolePersonaGuidance(context)
        val prompt = """
            你是反思员 Reviewer。
            请识别用户问题中最可能的错误点与风险，输出纯文本。
            要求：
            1. 给出 1~3 条风险提示；
            2. 每条尽量简短；
            3. 不要输出 Markdown。
            $personaGuidance

            用户问题：${input.userPrompt}
        """.trimIndent()
        return streamRoleAgent(
            context = context,
            stage = "reviewer_stream",
            agentId = "reviewer",
            agentName = "反思员",
            role = ROLE_REVIEWER,
            prompt = prompt,
            emit = emit,
            seq = seq,
            isCancelled = isCancelled
        ).let { execution ->
            execution.copy(
                output = execution.output.copy(
                    risks = extractRisks(execution.output.answer)
                )
            )
        }
    }

    private fun streamRoleAgent(
        context: OrchestrationContext,
        stage: String,
        agentId: String,
        agentName: String,
        role: String,
        prompt: String,
        emit: (StreamEnvelopeEvent) -> Unit,
        seq: EventSequence,
        isCancelled: () -> Boolean
    ): RoleExecution {
        val started = System.nanoTime()
        val model = context.modelPolicy.assistantPrimaryModel.ifBlank { deepSeekProperties.streamModel }
        val collected = StringBuilder()

        val result = aiStreamingGateway.streamText(
            request = AiStreamingRequest(
                systemPrompt = buildRoleSystemPrompt(context, agentName),
                userPrompt = prompt,
                model = model,
                thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                includeReasoning = deepSeekProperties.streamExposeReasoning
            ),
            onChunk = { chunk ->
                if (isCancelled()) throw CancellationException("client disconnected")
                checkDeadline(context)
                chunk.content?.takeIf { it.isNotBlank() }?.let { content ->
                    collected.append(content)
                    emitAgentDelta(
                        emit = emit,
                        seq = seq,
                        stage = stage,
                        agentId = agentId,
                        agentName = agentName,
                        text = content
                    )
                }
            },
            isCancelled = isCancelled
        )

        val answer = collected.toString().trim().ifBlank { result.content.trim() }
        if (answer.isBlank()) {
            throw IllegalStateException("$role returned blank content")
        }
        return RoleExecution(
            output = AgentOutput(
                answer = answer,
                evidence = answer.lineSequence().take(2).map { it.trim() }.filter { it.isNotBlank() }.toList()
            ),
            trace = AgentExecutionTrace(
                agent = role,
                status = "SUCCESS",
                model = result.model,
                durationMs = elapsedMs(started),
                message = "streamed"
            ),
            fallbackUsed = false
        )
    }

    private fun runCoachSync(
        context: OrchestrationContext,
        input: AgentInput,
        solver: AgentOutput,
        reviewer: AgentOutput
    ): RoleExecution {
        val started = System.nanoTime()
        val coachPrompt = buildCoachPrompt(input, solver, reviewer)
        val single = runSingleAgentSync(
            context = context,
            input = input.copy(
                systemPrompt = input.systemPrompt,
                userPrompt = coachPrompt
            ),
            actions = emptyList(),
            traces = emptyList()
        )

        val trace = AgentExecutionTrace(
            agent = ROLE_COACH,
            status = "SUCCESS",
            model = single.usedModel,
            durationMs = elapsedMs(started),
            message = "coach completed"
        )
        return RoleExecution(
            output = AgentOutput(answer = single.output.answer),
            trace = trace,
            fallbackUsed = single.fallbackOccurred
        )
    }

    private fun runCoachStream(
        context: OrchestrationContext,
        input: AgentInput,
        solver: AgentOutput,
        reviewer: AgentOutput,
        emitDelta: (text: String, field: String) -> Unit,
        isCancelled: () -> Boolean
    ): StreamRoleExecution {
        val started = System.nanoTime()
        val coachPrompt = buildCoachPrompt(input, solver, reviewer)
        val streamResult = runSingleAgentStream(
            context = context,
            input = input.copy(
                systemPrompt = input.systemPrompt,
                userPrompt = coachPrompt
            ),
            emitDelta = emitDelta,
            isCancelled = isCancelled,
            actions = emptyList(),
            traces = emptyList()
        )

        val trace = AgentExecutionTrace(
            agent = ROLE_COACH,
            status = "SUCCESS",
            model = streamResult.usedModel,
            durationMs = elapsedMs(started),
            message = "coach streamed"
        )
        return StreamRoleExecution(
            content = streamResult.output.answer,
            trace = trace,
            fallbackUsed = streamResult.fallbackOccurred,
            retryCount = streamResult.retryCount,
            firstTokenMs = streamResult.firstTokenMs
        )
    }

    private fun runSingleAgentSync(
        context: OrchestrationContext,
        input: AgentInput,
        actions: List<AgentAction> = resolveActions(extractIntentText(input)),
        traces: List<AgentExecutionTrace> = invokeToolsIfNeeded(context, extractIntentText(input)),
        forceFallbackFlag: Boolean = false,
        fallbackMessage: String? = null
    ): AssistantOrchestrationResult {
        val startNanos = System.nanoTime()
        val primaryModel = context.modelPolicy.assistantPrimaryModel.ifBlank { deepSeekProperties.judgeModel }
        val fallbackModel = normalizeFallbackModel(context.modelPolicy.assistantFallbackModel, primaryModel)
        val inputWithTools = attachToolContext(input, traces)
        val messages = toMessages(inputWithTools)

        val localTraces = traces.toMutableList()
        val primary = deepSeekClient.chatTextWithMeta(messages, modelOverride = primaryModel)
        if (primary.isSuccess) {
            finalizeDeferredPlanCreate(
                context = context,
                userPrompt = extractIntentText(input),
                assistantAnswer = primary.content.orEmpty(),
                traces = localTraces
            )
            localTraces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "SUCCESS",
                model = primaryModel,
                durationMs = primary.durationMs,
                message = fallbackMessage
            )
            return AssistantOrchestrationResult(
                output = AgentOutput(answer = primary.content.orEmpty(), nextAction = actions.firstOrNull()?.type),
                usedModel = primaryModel,
                fallbackOccurred = forceFallbackFlag,
                retryCount = primary.retryCount,
                firstTokenMs = null,
                totalMs = elapsedMs(startNanos),
                actions = actions,
                agentsTrace = localTraces
            )
        }

        if (canTryFallback(primary.errorType, fallbackModel)) {
            val fallback = deepSeekClient.chatTextWithMeta(messages, modelOverride = fallbackModel)
            if (fallback.isSuccess) {
                finalizeDeferredPlanCreate(
                    context = context,
                    userPrompt = extractIntentText(input),
                    assistantAnswer = fallback.content.orEmpty(),
                    traces = localTraces
                )
                localTraces += AgentExecutionTrace(
                    agent = ROLE_COORDINATOR,
                    status = "FALLBACK_SUCCESS",
                    model = fallbackModel,
                    durationMs = fallback.durationMs,
                    message = fallbackMessage
                )
                return AssistantOrchestrationResult(
                    output = AgentOutput(answer = fallback.content.orEmpty(), nextAction = actions.firstOrNull()?.type),
                    usedModel = fallbackModel!!,
                    fallbackOccurred = true,
                    retryCount = fallback.retryCount,
                    firstTokenMs = null,
                    totalMs = elapsedMs(startNanos),
                    actions = actions,
                    agentsTrace = localTraces
                )
            }
        }

        throw buildFailure("assistant single-agent failed", primary, context.requestId)
    }

    private fun runSingleAgentStream(
        context: OrchestrationContext,
        input: AgentInput,
        emitDelta: (text: String, field: String) -> Unit,
        isCancelled: () -> Boolean,
        actions: List<AgentAction> = resolveActions(extractIntentText(input)),
        traces: List<AgentExecutionTrace> = invokeToolsIfNeeded(context, extractIntentText(input)),
        forceFallbackFlag: Boolean = false,
        fallbackMessage: String? = null
    ): AssistantOrchestrationResult {
        val startNanos = System.nanoTime()
        val primaryModel = context.modelPolicy.assistantPrimaryModel.ifBlank { deepSeekProperties.streamModel }
        val fallbackModel = normalizeFallbackModel(context.modelPolicy.assistantFallbackModel, primaryModel)
        val inputWithTools = attachToolContext(input, traces)

        fun streamBy(model: String): AiStreamingResult {
            return aiStreamingGateway.streamText(
                request = AiStreamingRequest(
                    systemPrompt = inputWithTools.systemPrompt,
                    userPrompt = inputWithTools.userPrompt,
                    model = model,
                    thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                    includeReasoning = deepSeekProperties.streamExposeReasoning
                ),
                onChunk = { chunk ->
                    if (isCancelled()) throw CancellationException("client disconnected")
                    chunk.content?.takeIf { it.isNotBlank() }?.let { emitDelta(it, "content") }
                    if (deepSeekProperties.streamExposeReasoning) {
                        chunk.reasoning?.takeIf { it.isNotBlank() }?.let { emitDelta(it, "reasoning") }
                    }
                },
                isCancelled = isCancelled
            )
        }

        val localTraces = traces.toMutableList()
        val primaryAttempt = runCatching { streamBy(primaryModel) }
        if (primaryAttempt.isSuccess) {
            val streamed = primaryAttempt.getOrThrow()
            finalizeDeferredPlanCreate(
                context = context,
                userPrompt = extractIntentText(input),
                assistantAnswer = streamed.content,
                traces = localTraces
            )
            localTraces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "SUCCESS",
                model = primaryModel,
                durationMs = streamed.totalMs,
                message = fallbackMessage
            )
            return AssistantOrchestrationResult(
                output = AgentOutput(answer = streamed.content, nextAction = actions.firstOrNull()?.type),
                usedModel = primaryModel,
                fallbackOccurred = forceFallbackFlag,
                retryCount = streamed.retryCount,
                firstTokenMs = streamed.firstDeltaMs,
                totalMs = elapsedMs(startNanos),
                actions = actions,
                agentsTrace = localTraces
            )
        }

        val primaryError = primaryAttempt.exceptionOrNull()
        if (primaryError is CancellationException) throw primaryError

        if (fallbackModel != null) {
            val fallbackAttempt = runCatching { streamBy(fallbackModel) }
            if (fallbackAttempt.isSuccess) {
                val streamed = fallbackAttempt.getOrThrow()
                finalizeDeferredPlanCreate(
                    context = context,
                    userPrompt = extractIntentText(input),
                    assistantAnswer = streamed.content,
                    traces = localTraces
                )
                localTraces += AgentExecutionTrace(
                    agent = ROLE_COORDINATOR,
                    status = "FALLBACK_SUCCESS",
                    model = fallbackModel,
                    durationMs = streamed.totalMs,
                    message = fallbackMessage
                )
                return AssistantOrchestrationResult(
                    output = AgentOutput(answer = streamed.content, nextAction = actions.firstOrNull()?.type),
                    usedModel = fallbackModel,
                    fallbackOccurred = true,
                    retryCount = streamed.retryCount,
                    firstTokenMs = streamed.firstDeltaMs,
                    totalMs = elapsedMs(startNanos),
                    actions = actions,
                    agentsTrace = localTraces
                )
            }
            val fallbackError = fallbackAttempt.exceptionOrNull()
            if (fallbackError is CancellationException) throw fallbackError
            throw IllegalStateException(
                "single-agent stream failed on primary+fallback: primary=${primaryError?.message}, fallback=${fallbackError?.message}",
                fallbackError ?: primaryError
            )
        }

        throw IllegalStateException(
            "single-agent stream failed: ${primaryError?.message}",
            primaryError
        )
    }

    private fun resolveActions(userPrompt: String): List<AgentAction> {
        val normalized = userPrompt.lowercase()
        val actions = mutableListOf<AgentAction>()
        val hasPlanningContext = normalized.contains("计划") || normalized.contains("日程")

        // 优先级：拍照 > 背诵 > 错题本 > 计划新增/删除 > 目标日
        if (PHOTO_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            actions += AgentAction(type = "OPEN_PHOTO_SOLVER", label = "去拍照解析")
        }
        if (RECITE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            actions += AgentAction(type = "OPEN_RECITE_CHECK", label = "去背诵检查")
        }
        if (WRONGBOOK_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            actions += AgentAction(type = "OPEN_WRONGBOOK", label = "查看错题本")
        }
        if (
            PLAN_ADD_INTENT_KEYWORDS.any { normalized.contains(it) } ||
            (hasPlanningContext && PLAN_ADD_VERBS.any { normalized.contains(it) })
        ) {
            actions += AgentAction(type = "OPEN_PLAN_ADD", label = "去添加计划")
        }
        if (
            PLAN_DELETE_INTENT_KEYWORDS.any { normalized.contains(it) } ||
            (hasPlanningContext && PLAN_DELETE_VERBS.any { normalized.contains(it) })
        ) {
            actions += AgentAction(type = "OPEN_PLAN_DELETE", label = "去删除计划")
        }
        if (TARGET_DATE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            actions += AgentAction(type = "OPEN_TARGET_DATE_EDITOR", label = "去设置目标日")
        }

        return actions.distinctBy { it.type }.take(6)
    }

    private fun invokeToolsIfNeeded(
        context: OrchestrationContext,
        userPrompt: String
    ): List<AgentExecutionTrace> {
        val traces = mutableListOf<AgentExecutionTrace>()
        val text = userPrompt.trim()
        val normalized = text.lowercase()
        val hasPlanningContext = normalized.contains("计划") || normalized.contains("日程")

        if (WRONGBOOK_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            traces += executeWrongbookQueryTool(context)
        }

        if (hasPlanningContext || normalized.contains("安排")) {
            traces += executePlanQueryTool(context)
        }

        val shouldCreate = PLAN_ADD_INTENT_KEYWORDS.any { normalized.contains(it) } ||
            (hasPlanningContext && PLAN_ADD_VERBS.any { normalized.contains(it) })
        if (shouldCreate) {
            if (hasExplicitPlanDateHint(text)) {
                traces += executePlanCreateTool(context, text)
            } else {
                traces += AgentExecutionTrace(
                    agent = TOOL_PLAN_CREATE,
                    status = "READY",
                    model = "tool",
                    durationMs = 0,
                    message = "awaiting assistant schedule output"
                )
            }
        }

        if (
            normalized.contains("修改计划") ||
            normalized.contains("更新计划") ||
            normalized.contains("调整计划") ||
            normalized.contains("修改日程") ||
            normalized.contains("更新日程") ||
            normalized.contains("调整日程")
        ) {
            traces += AgentExecutionTrace(
                agent = TOOL_PLAN_UPDATE,
                status = "READY",
                model = "tool",
                durationMs = 0,
                message = "plan_update_tool prepared"
            )
        }

        val shouldDelete = PLAN_DELETE_INTENT_KEYWORDS.any { normalized.contains(it) } ||
            (hasPlanningContext && PLAN_DELETE_VERBS.any { normalized.contains(it) })
        if (shouldDelete) {
            traces += executePlanDeleteTool(context, text)
        }

        if (TARGET_DATE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            traces += executeTargetDateUpdateTool(context, text)
        }

        return traces
    }

    private fun executePlanQueryTool(context: OrchestrationContext): AgentExecutionTrace {
        val started = System.nanoTime()
        val weekStart = startOfWeek(LocalDate.now())
        return runCatching {
            val tasks = planService.listByWeek(context.userId, weekStart).tasks
            val summary = tasks
                .sortedBy { "${it.startDate}-${it.id}" }
                .take(4)
                .joinToString("|") { task ->
                    "${task.id}:${task.title.take(18)}@${task.startDate}(${task.status})"
                }
                .ifBlank { "none" }
            AgentExecutionTrace(
                agent = TOOL_PLAN_QUERY,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "weekTaskCount=${tasks.size}; top=$summary"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_PLAN_QUERY,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun executeWrongbookQueryTool(context: OrchestrationContext): AgentExecutionTrace {
        val started = System.nanoTime()
        return runCatching {
            val rows = context.spaceId?.let { wrongBookRepository.findByUser(context.userId, it) }
                ?: wrongBookRepository.findByUser(context.userId)
            val topTags = rows
                .groupingBy { it.knowledgeTag }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(3)
                .joinToString("|") { "${it.key}(${it.value})" }
                .ifBlank { "none" }
            val recent = rows
                .take(3)
                .joinToString("|") { row ->
                    "${row.id}:${row.knowledgeTag}-${row.questionText.take(18)}"
                }
                .ifBlank { "none" }
            AgentExecutionTrace(
                agent = TOOL_WRONGBOOK_QUERY,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "wrongCount=${rows.size}; topTags=$topTags; recent=$recent"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_WRONGBOOK_QUERY,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun executePlanCreateTool(context: OrchestrationContext, text: String): AgentExecutionTrace {
        val started = System.nanoTime()
        val intent = parsePlanCreateIntent(text)
        return runCatching {
            val created = planService.create(
                PlanCreateRequest(
                    userId = context.userId,
                    planType = intent.planType,
                    title = intent.title,
                    startDate = intent.startDate,
                    endDate = intent.endDate,
                    isLongTerm = intent.isLongTerm
                )
            )
            AgentExecutionTrace(
                agent = TOOL_PLAN_CREATE,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "created planId=${created.id}"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_PLAN_CREATE,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun finalizeDeferredPlanCreate(
        context: OrchestrationContext,
        userPrompt: String,
        assistantAnswer: String,
        traces: MutableList<AgentExecutionTrace>
    ) {
        val readyIndex = traces.indexOfLast { trace ->
            trace.agent == TOOL_PLAN_CREATE && trace.status == "READY"
        }
        if (readyIndex < 0) return
        traces.removeAt(readyIndex)

        val started = System.nanoTime()
        val drafts = buildPlanDraftsForDeferredCreate(userPrompt, assistantAnswer)
        if (drafts.isEmpty()) {
            traces += AgentExecutionTrace(
                agent = TOOL_PLAN_CREATE,
                status = "SKIPPED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "no schedule date extracted"
            )
            return
        }

        var createdCount = 0
        var skippedCount = 0
        var failedCount = 0
        val createdIds = mutableListOf<Long>()

        drafts.take(MAX_AUTO_PLAN_CREATE_COUNT).forEach { draft ->
            val exists = runCatching {
                planService.listByDay(context.userId, draft.date)
                    .any { item -> item.title.trim() == draft.title.trim() }
            }.getOrDefault(false)
            if (exists) {
                skippedCount += 1
                return@forEach
            }

            runCatching {
                planService.create(
                    PlanCreateRequest(
                        userId = context.userId,
                        planType = draft.planType,
                        title = draft.title,
                        startDate = draft.date,
                        endDate = draft.date,
                        isLongTerm = false
                    )
                )
            }.onSuccess { created ->
                createdCount += 1
                createdIds += created.id
            }.onFailure {
                failedCount += 1
            }
        }

        val status = when {
            createdCount > 0 && failedCount == 0 -> "SUCCESS"
            createdCount > 0 -> "PARTIAL"
            failedCount > 0 -> "FAILED"
            else -> "SKIPPED"
        }
        val idSummary = createdIds.joinToString(",").ifBlank { "none" }
        traces += AgentExecutionTrace(
            agent = TOOL_PLAN_CREATE,
            status = status,
            model = "tool",
            durationMs = elapsedMs(started),
            message = "created=$createdCount skipped=$skippedCount failed=$failedCount ids=$idSummary"
        )
    }

    private fun buildPlanDraftsForDeferredCreate(
        userPrompt: String,
        assistantAnswer: String
    ): List<PlanDraftEntry> {
        val intent = parsePlanCreateIntent(userPrompt)
        val normalizedAnswer = assistantAnswer.trim()
        val drafts = mutableListOf<PlanDraftEntry>()

        val segments = normalizedAnswer
            .lineSequence()
            .flatMap { line -> line.split('；', ';').asSequence() }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toList()

        segments.forEachIndexed { index, segment ->
            val date = resolveDateFromSegment(segment, intent.startDate) ?: return@forEachIndexed
            val title = extractPlanTitleFromSegment(segment, intent.title, date, index)
            val planType = resolvePlanType(segment, intent.planType)
            drafts += PlanDraftEntry(
                planType = planType,
                title = title,
                date = date
            )
        }

        if (drafts.isEmpty()) {
            var cursor = intent.startDate
            var dayIndex = 1
            while (!cursor.isAfter(intent.endDate) && dayIndex <= MAX_AUTO_PLAN_CREATE_COUNT) {
                val suffix = if (intent.endDate.isAfter(intent.startDate)) " 第${dayIndex}天" else ""
                drafts += PlanDraftEntry(
                    planType = intent.planType,
                    title = "${intent.title}$suffix".take(200),
                    date = cursor
                )
                cursor = cursor.plusDays(1)
                dayIndex += 1
            }
        }

        return drafts
            .filter { it.title.isNotBlank() }
            .distinctBy { "${it.date}|${it.title.lowercase()}" }
    }

    private fun resolveDateFromSegment(segment: String, referenceDate: LocalDate): LocalDate? {
        return when {
            segment.contains("后天") -> referenceDate.plusDays(2)
            segment.contains("明天") -> referenceDate.plusDays(1)
            segment.contains("今天") -> referenceDate
            else -> {
                val dayIndex = DAY_INDEX_REGEX.find(segment)?.groupValues?.getOrNull(1)?.toIntOrNull()
                    ?: DAY_INDEX_EN_REGEX.find(segment)?.groupValues?.getOrNull(1)?.toIntOrNull()
                if (dayIndex != null && dayIndex in 1..MAX_AUTO_PLAN_CREATE_COUNT) {
                    return referenceDate.plusDays((dayIndex - 1).toLong())
                }
                val token = DATE_TOKEN_REGEX.find(segment)?.value ?: return null
                parseDateToken(token, referenceDate)
            }
        }
    }

    private fun extractPlanTitleFromSegment(
        segment: String,
        fallbackTitle: String,
        date: LocalDate,
        index: Int
    ): String {
        val cleaned = segment
            .replace(DATE_TOKEN_REGEX, "")
            .replace(RELATIVE_DAY_REGEX, "")
            .replace(DAY_INDEX_REGEX, "")
            .replace(DAY_INDEX_EN_REGEX, "")
            .replace(Regex("^[\\-•*\\d.、\\s]+"), "")
            .trim(' ', '，', ',', '。', '；', ';', ':', '：', '-', '—')
            .take(200)
        if (cleaned.isNotBlank()) return cleaned
        return if (index <= 0) {
            "$fallbackTitle-$date".take(200)
        } else {
            "$fallbackTitle 第${index + 1}天".take(200)
        }
    }

    private fun resolvePlanType(text: String, defaultType: String): String {
        val normalized = text.lowercase()
        return when {
            RECITE_INTENT_KEYWORDS.any { normalized.contains(it) } -> "RECITE"
            PHOTO_INTENT_KEYWORDS.any { normalized.contains(it) } -> "PHOTO"
            normalized.contains("背诵") || normalized.contains("朗读") || normalized.contains("默写") -> "RECITE"
            normalized.contains("拍照") || normalized.contains("拍题") || normalized.contains("搜题") -> "PHOTO"
            else -> defaultType
        }
    }

    private fun hasExplicitPlanDateHint(text: String): Boolean {
        return RANGE_BETWEEN_DATE_REGEX.containsMatchIn(text) ||
            RANGE_END_DATE_REGEX.containsMatchIn(text) ||
            DATE_TOKEN_REGEX.containsMatchIn(text) ||
            RELATIVE_DAY_REGEX.containsMatchIn(text) ||
            DAY_INDEX_REGEX.containsMatchIn(text) ||
            DAY_INDEX_EN_REGEX.containsMatchIn(text)
    }

    private fun executePlanDeleteTool(context: OrchestrationContext, text: String): AgentExecutionTrace {
        val started = System.nanoTime()
        val planId = extractPlanId(text) ?: resolvePlanIdByKeyword(context, text)
            ?: return AgentExecutionTrace(
                agent = TOOL_PLAN_DELETE,
                status = "SKIPPED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "plan id/title missing or ambiguous"
            )

        return runCatching {
            val deleted = planService.delete(context.userId, planId)
            AgentExecutionTrace(
                agent = TOOL_PLAN_DELETE,
                status = if (deleted.deleted) "SUCCESS" else "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "deleted planId=${deleted.id}"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_PLAN_DELETE,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun resolvePlanIdByKeyword(context: OrchestrationContext, text: String): Long? {
        val keyword = extractPlanDeleteKeyword(text) ?: return null
        val weekStart = startOfWeek(LocalDate.now())
        val tasks = runCatching { planService.listByWeek(context.userId, weekStart).tasks }.getOrNull()
            ?: return null
        val matched = tasks.filter { task ->
            val title = task.title.trim()
            title.contains(keyword, ignoreCase = true) || keyword.contains(title, ignoreCase = true)
        }
        return if (matched.size == 1) matched.first().id else null
    }

    private fun executeTargetDateUpdateTool(context: OrchestrationContext, text: String): AgentExecutionTrace {
        val started = System.nanoTime()
        val examDate = parseDateFromText(text)
        val goalFromPrompt = extractGoal(text)
        if (examDate == null && goalFromPrompt == null) {
            return AgentExecutionTrace(
                agent = TOOL_TARGET_DATE_UPDATE,
                status = "SKIPPED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "target goal/date missing"
            )
        }

        val spaceId = context.spaceId ?: runCatching { learningSpaceService.requireActiveSpaceId(context.userId) }.getOrNull()
            ?: return AgentExecutionTrace(
                agent = TOOL_TARGET_DATE_UPDATE,
                status = "SKIPPED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "active space missing"
            )

        val currentGoal = runCatching { learningSpaceService.current(context.userId).goal }.getOrNull()
        val resolvedGoal = when {
            !goalFromPrompt.isNullOrBlank() -> goalFromPrompt
            examDate != null -> currentGoal?.takeIf { it.isNotBlank() } ?: DEFAULT_TARGET_GOAL
            else -> null
        }

        return runCatching {
            val updated = learningSpaceService.update(
                spaceId = spaceId,
                request = SpaceUpdateRequest(
                    userId = context.userId,
                    goal = resolvedGoal,
                    examDate = examDate
                )
            )
            AgentExecutionTrace(
                agent = TOOL_TARGET_DATE_UPDATE,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "updated goal=${updated.goal ?: "null"} examDate=${updated.examDate ?: "null"}"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_TARGET_DATE_UPDATE,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun parsePlanCreateIntent(text: String): PlanCreateIntent {
        val normalized = text.lowercase()
        val range = parseDateRangeFromText(text)
        val startDate = range?.first ?: parseDateFromText(text) ?: LocalDate.now()
        val rangeEndDate = range?.second ?: parseEndDateFromText(text, startDate)
        val rollingDays = parsePlanWindowDays(text)
        val weekHintEndDate = if (normalized.contains("本周") || normalized.contains("这周")) {
            startOfWeek(startDate).plusDays(6)
        } else {
            null
        }
        val rollingEndDate = rollingDays?.let { days ->
            if (days <= 1) startDate else startDate.plusDays((days - 1).toLong())
        }
        val longTermHint = normalized.contains("长期") || normalized.contains("阶段")
        val endDate = when {
            rangeEndDate != null && !rangeEndDate.isBefore(startDate) -> rangeEndDate
            weekHintEndDate != null && !weekHintEndDate.isBefore(startDate) -> weekHintEndDate
            rollingEndDate != null && !rollingEndDate.isBefore(startDate) -> rollingEndDate
            longTermHint -> startDate.plusDays(6)
            else -> startDate
        }
        val isLongTerm = longTermHint || endDate.isAfter(startDate)
        val planType = when {
            RECITE_INTENT_KEYWORDS.any { normalized.contains(it) } -> "RECITE"
            PHOTO_INTENT_KEYWORDS.any { normalized.contains(it) } -> "PHOTO"
            normalized.contains("背诵") || normalized.contains("朗读") || normalized.contains("默写") -> "RECITE"
            normalized.contains("拍照") || normalized.contains("拍题") || normalized.contains("搜题") -> "PHOTO"
            else -> "REVIEW"
        }
        val title = extractPlanTitle(text, planType, startDate)
        return PlanCreateIntent(
            planType = planType,
            title = title,
            startDate = startDate,
            endDate = endDate,
            isLongTerm = isLongTerm
        )
    }

    private fun extractPlanTitle(text: String, planType: String, startDate: LocalDate): String {
        val fromColon = PLAN_TITLE_AFTER_COLON_REGEX.find(text)?.groupValues?.getOrNull(1)
        val fromQuote = PLAN_TITLE_QUOTE_REGEX.find(text)?.groupValues?.getOrNull(1)
        val raw = fromColon ?: fromQuote ?: ""
        val cleaned = raw
            .replace(PLAN_DATE_FRAGMENT_REGEX, "")
            .replace("类型", "")
            .trim(' ', '，', ',', '。', '；', ';', ':', '：')
            .take(200)
        if (cleaned.isNotBlank()) return cleaned

        val typeLabel = when (planType) {
            "RECITE" -> "背诵"
            "PHOTO" -> "拍照"
            else -> "复习"
        }
        return "${typeLabel}计划-$startDate"
    }

    private fun extractPlanId(text: String): Long? {
        PLAN_ID_PATTERNS.forEach { pattern ->
            val matched = pattern.find(text)?.groupValues?.getOrNull(1)
            val parsed = matched?.toLongOrNull()
            if (parsed != null && parsed > 0) return parsed
        }
        return null
    }

    private fun extractPlanDeleteKeyword(text: String): String? {
        val fromQuote = PLAN_TITLE_QUOTE_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.length in 2..80 }
        if (!fromQuote.isNullOrBlank()) return fromQuote

        val raw = PLAN_DELETE_TITLE_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.trim(' ', '，', ',', '。', '；', ';', ':', '：')
            ?: return null
        if (raw.length !in 2..80) return null
        if (raw.all { it.isDigit() }) return null
        if (raw.contains("id", ignoreCase = true)) return null
        return raw
    }

    private fun extractGoal(text: String): String? {
        GOAL_PATTERNS.forEach { pattern ->
            val value = pattern.find(text)?.groupValues?.getOrNull(1)
                ?.trim()
                ?.trim('，', ',', '。', '；', ';', ':', '：', ' ')
            if (!value.isNullOrBlank()) return value.take(255)
        }
        return null
    }

    private fun parseDateFromText(text: String): LocalDate? {
        val today = LocalDate.now()
        if (text.contains("后天")) return today.plusDays(2)
        if (text.contains("明天")) return today.plusDays(1)
        if (text.contains("今天")) return today

        val matched = DATE_TOKEN_REGEX.find(text) ?: return null
        return parseDateToken(matched.value)
    }

    private fun parseEndDateFromText(text: String, startDate: LocalDate? = null): LocalDate? {
        val matched = RANGE_END_DATE_REGEX.find(text)?.groupValues?.getOrNull(1) ?: return null
        return parseDateToken(matched, startDate ?: LocalDate.now())
    }

    private fun parsePlanWindowDays(text: String): Int? {
        val days = PLAN_WINDOW_DAYS_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        return days.coerceIn(1, MAX_AUTO_PLAN_CREATE_COUNT)
    }

    private fun parseDateRangeFromText(text: String): Pair<LocalDate, LocalDate>? {
        val matched = RANGE_BETWEEN_DATE_REGEX.find(text) ?: return null
        val startToken = matched.groupValues.getOrNull(1).orEmpty()
        val endToken = matched.groupValues.getOrNull(2).orEmpty()
        val startDate = parseDateToken(startToken, LocalDate.now()) ?: return null
        var endDate = parseDateToken(endToken, startDate) ?: return null
        if (endDate.isBefore(startDate) && !YEAR_IN_TOKEN_REGEX.containsMatchIn(endToken)) {
            endDate = endDate.plusYears(1)
        }
        return startDate to endDate
    }

    private fun parseDateToken(token: String, referenceDate: LocalDate = LocalDate.now()): LocalDate? {
        val normalized = token
            .trim(' ', '，', ',', '。', '；', ';', ':', '：')
            .replace("年", "-")
            .replace("月", "-")
            .replace("日", "")
            .replace("/", "-")
            .replace(".", "-")
            .replace(Regex("-+"), "-")
            .trim('-')
        val parts = normalized.split("-").filter { it.isNotBlank() }
        return runCatching {
            when (parts.size) {
                3 -> LocalDate.of(parts[0].toInt(), parts[1].toInt(), parts[2].toInt())
                2 -> {
                    var date = LocalDate.of(referenceDate.year, parts[0].toInt(), parts[1].toInt())
                    if (date.isBefore(referenceDate)) {
                        date = date.plusYears(1)
                    }
                    date
                }
                else -> null
            }
        }.getOrElse { null }
    }

    private fun startOfWeek(date: LocalDate): LocalDate {
        val shift = date.dayOfWeek.value - 1
        return date.minusDays(shift.toLong())
    }

    private fun extractIntentText(input: AgentInput): String {
        val raw = input.metadata["rawMessage"] as? String
        return raw?.takeIf { it.isNotBlank() } ?: input.userPrompt
    }

    private fun emitAgentDelta(
        emit: (StreamEnvelopeEvent) -> Unit,
        seq: EventSequence,
        stage: String,
        agentId: String,
        agentName: String,
        text: String
    ) {
        emit(
            StreamEnvelopeEvent.delta(
                seq = seq.next(),
                stage = stage,
                delta = text,
                payload = mapOf(
                    "channel" to "agent",
                    "field" to "agent",
                    "agentId" to agentId,
                    "agentName" to agentName,
                    "text" to text,
                    "stage" to stage
                )
            )
        )
    }

    private fun buildCoachPrompt(
        input: AgentInput,
        solver: AgentOutput,
        reviewer: AgentOutput
    ): String {
        return """
            你是学习教练 Coach，请综合解题员与反思员结论，给学生最终答复。
            输出要求：
            1. 中文，具体可执行，20~320字；
            2. 结构建议：思路 -> 步骤 -> 结论 -> 易错点；
            3. 不要输出 Markdown。

            原始问题：${input.userPrompt}
            解题员建议：${solver.answer}
            反思员风险：${reviewer.risks.joinToString("；").ifBlank { reviewer.answer }}
        """.trimIndent()
    }

    private fun mergeEvidence(first: List<String>, second: List<String>): List<String> {
        return (first + second)
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)
    }

    private fun extractRisks(answer: String): List<String> {
        val lines = answer
            .lineSequence()
            .map { it.trim().trimStart('-', '•', '1', '2', '3', '4', '.', '、', ' ') }
            .filter { it.isNotBlank() }
            .toList()

        val risks = lines.filter { line ->
            line.contains("错") || line.contains("易") || line.contains("风险") || line.contains("注意")
        }
        return (if (risks.isNotEmpty()) risks else lines).take(3)
    }

    private fun callTextWithPrimaryModel(
        context: OrchestrationContext,
        prompt: String,
        systemPrompt: String = buildRoleSystemPrompt(context, "学习助手")
    ): String {
        val model = context.modelPolicy.assistantPrimaryModel.ifBlank { deepSeekProperties.judgeModel }
        val result = deepSeekClient.chatTextWithMeta(
            messages = listOf(
                DeepSeekMessage(role = "system", content = systemPrompt),
                DeepSeekMessage(role = "user", content = prompt)
            ),
            modelOverride = model
        )
        if (!result.isSuccess) {
            throw IllegalStateException(
                "agent call failed model=$model errorType=${result.errorType ?: DeepSeekErrorType.UNKNOWN}"
            )
        }
        return result.content.orEmpty().trim()
    }

    private fun buildRolePersonaGuidance(context: OrchestrationContext): String {
        val persona = resolvePersonaSlot(context) ?: return ""
        return "请在表达风格上体现助教设定：名称=${persona.assistantName}，人设=${persona.assistantBio}。"
    }

    private fun buildRoleSystemPrompt(context: OrchestrationContext, roleName: String): String {
        val base = "你是学习助手，当前扮演$roleName，输出纯文本。"
        val persona = resolvePersonaSlot(context) ?: return base
        return """
            $base
            你需要严格遵循以下自定义助教设定并保持一致：
            - 助教名称：${persona.assistantName}
            - 助教人设：${persona.assistantBio}
        """.trimIndent()
    }

    private fun resolveCoachAgentName(context: OrchestrationContext): String {
        return resolvePersonaSlot(context)?.assistantName?.takeIf { it.isNotBlank() } ?: "学习教练"
    }

    private fun resolvePersonaSlot(context: OrchestrationContext): PersonaSlot? {
        val slot = context.customAgentSlots.firstOrNull { it.enabled && it.slotId == "assistant_persona" } ?: return null
        val name = (slot.card["assistantName"] as? String)?.trim().orEmpty()
        val bio = (slot.card["assistantBio"] as? String)?.trim().orEmpty()
        if (name.isBlank()) return null
        return PersonaSlot(
            assistantName = name,
            assistantBio = bio
        )
    }

    private fun attachToolContext(
        input: AgentInput,
        traces: List<AgentExecutionTrace>
    ): AgentInput {
        if (input.userPrompt.contains(TOOL_CONTEXT_MARKER)) return input
        val requiresScheduleOutput = traces.any { trace ->
            trace.agent == TOOL_PLAN_CREATE && trace.status == "READY"
        }
        val toolLines = traces
            .filter { trace ->
                trace.agent in TOOL_CONTEXT_AGENTS &&
                    trace.status == "SUCCESS" &&
                    !trace.message.isNullOrBlank()
            }
            .mapNotNull { trace ->
                trace.message?.trim()?.takeIf { it.isNotBlank() }?.let { "${trace.agent}: $it" }
            }
            .take(6)
        if (toolLines.isEmpty() && !requiresScheduleOutput) return input

        val enrichedPrompt = buildString {
            append(input.userPrompt.trim())
            if (toolLines.isNotEmpty()) {
                append("\n\n")
                append(TOOL_CONTEXT_MARKER)
                append('\n')
                toolLines.forEach { line ->
                    append("- ")
                    append(line)
                    append('\n')
                }
                append("请优先使用以上工具读取结果回答。若数据为空请明确说明。")
            }
            if (requiresScheduleOutput) {
                append("\n\n")
                append("【写入计划格式要求】\n")
                append("你必须输出按日期编排的任务清单，每行一个日期任务。\n")
                append("优先格式：YYYY-MM-DD：任务内容。\n")
                append("若用户未提供日期，请从今天开始给出至少3天计划。")
            }
        }
        return input.copy(userPrompt = enrichedPrompt)
    }

    private fun toMessages(input: AgentInput): List<DeepSeekMessage> {
        return listOf(
            DeepSeekMessage(role = "system", content = input.systemPrompt),
            DeepSeekMessage(role = "user", content = input.userPrompt)
        )
    }

    private fun canTryFallback(errorType: DeepSeekErrorType?, fallbackModel: String?): Boolean {
        if (fallbackModel.isNullOrBlank()) return false
        return when (errorType) {
            DeepSeekErrorType.TIMEOUT,
            DeepSeekErrorType.NETWORK,
            DeepSeekErrorType.SERVICE_UNAVAILABLE,
            DeepSeekErrorType.UNKNOWN,
            null -> true
            DeepSeekErrorType.AUTH -> false
        }
    }

    private fun normalizeFallbackModel(rawFallbackModel: String?, primaryModel: String): String? {
        val fallback = rawFallbackModel?.trim().orEmpty()
        if (fallback.isBlank()) return null
        if (fallback.equals(primaryModel, ignoreCase = true)) return null
        return fallback
    }

    private fun buildFailure(prefix: String, result: DeepSeekCallResult, requestId: String): IllegalStateException {
        log.warn(
            "{} requestId={} model={} errorType={} message={}",
            prefix,
            requestId,
            result.model,
            result.errorType ?: DeepSeekErrorType.UNKNOWN,
            result.errorMessage ?: "unknown"
        )
        return IllegalStateException(
            "$prefix requestId=$requestId model=${result.model} errorType=${result.errorType ?: DeepSeekErrorType.UNKNOWN} message=${result.errorMessage ?: "unknown"}"
        )
    }

    private fun computeRoleTimeoutMs(context: OrchestrationContext): Long {
        val remain = (context.deadlineMs - System.currentTimeMillis()).coerceAtLeast(1500L)
        return remain.coerceAtMost(12_000L)
    }

    private fun checkDeadline(context: OrchestrationContext) {
        if (System.currentTimeMillis() > context.deadlineMs) {
            throw TimeoutException("A2A role execution timeout")
        }
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    private data class RoleExecution(
        val output: AgentOutput,
        val trace: AgentExecutionTrace,
        val fallbackUsed: Boolean
    )

    private data class StreamRoleExecution(
        val content: String,
        val trace: AgentExecutionTrace,
        val fallbackUsed: Boolean,
        val retryCount: Int,
        val firstTokenMs: Long?
    )

    private data class PlanCreateIntent(
        val planType: String,
        val title: String,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val isLongTerm: Boolean
    )

    private data class PlanDraftEntry(
        val planType: String,
        val title: String,
        val date: LocalDate
    )

    private data class PersonaSlot(
        val assistantName: String,
        val assistantBio: String
    )

    private class EventSequence {
        private var value: Long = 0
        fun next(): Long {
            value += 1
            return value
        }
    }

    companion object {
        private const val ROLE_COORDINATOR = "Coordinator"
        private const val ROLE_SOLVER = "Solver"
        private const val ROLE_REVIEWER = "Reviewer"
        private const val ROLE_COACH = "Coach"
        private const val ROLE_CUSTOM_SLOT = "CustomAgentSlot"

        private const val TOOL_PLAN_QUERY = "plan_query_tool"
        private const val TOOL_WRONGBOOK_QUERY = "wrongbook_query_tool"
        private const val TOOL_PLAN_CREATE = "plan_create_tool"
        private const val TOOL_PLAN_UPDATE = "plan_update_tool"
        private const val TOOL_PLAN_DELETE = "plan_delete_tool"
        private const val TOOL_TARGET_DATE_UPDATE = "target_date_update_tool"
        private const val DEFAULT_TARGET_GOAL = "阶段冲刺目标"
        private const val TOOL_CONTEXT_MARKER = "【工具读取结果】"
        private const val MAX_AUTO_PLAN_CREATE_COUNT = 14
        private val TOOL_CONTEXT_AGENTS = setOf(TOOL_PLAN_QUERY, TOOL_WRONGBOOK_QUERY, TOOL_TARGET_DATE_UPDATE)

        private val PLAN_TITLE_AFTER_COLON_REGEX = Regex("计划\\s*[:：]\\s*([^，。,；;\\n]+)")
        private val PLAN_TITLE_QUOTE_REGEX = Regex("[“\"《]([^”\"》]+)[”\"》]")
        private val PLAN_DATE_FRAGMENT_REGEX = Regex("(日期|时间|目标日|考试日)\\s*[:：]?\\s*\\d{4}[年\\-/.]\\d{1,2}[月\\-/.]\\d{1,2}日?")
        private val PLAN_DELETE_TITLE_REGEX = Regex("(?:删除|移除|取消|删)\\s*(?:计划)?\\s*[:：]?\\s*([^，。,；;\\n]+)")
        private val PLAN_ID_PATTERNS = listOf(
            Regex("(?:计划)?\\s*(?:id|ID)\\s*[=:：]?\\s*(\\d+)"),
            Regex("(?:删除|移除|取消|删)\\s*(?:计划)?\\s*(\\d+)")
        )
        private val GOAL_PATTERNS = listOf(
            Regex("目标(?:是|为)\\s*([^，。,；;\\n]+)"),
            Regex("冲刺\\s*([^，。,；;\\n]+)")
        )
        private val DATE_TOKEN_REGEX = Regex("(?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?")
        private val RANGE_END_DATE_REGEX = Regex("(?:到|至)\\s*((?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)")
        private val RANGE_BETWEEN_DATE_REGEX = Regex(
            "((?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)\\s*(?:到|至|~|～|-)\\s*((?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)"
        )
        private val PLAN_WINDOW_DAYS_REGEX = Regex("(?:接下来|未来|后续)?\\s*(\\d{1,2})\\s*天")
        private val RELATIVE_DAY_REGEX = Regex("今天|明天|后天")
        private val DAY_INDEX_REGEX = Regex("第\\s*(\\d{1,2})\\s*天")
        private val DAY_INDEX_EN_REGEX = Regex("day\\s*(\\d{1,2})", RegexOption.IGNORE_CASE)
        private val YEAR_IN_TOKEN_REGEX = Regex("\\d{4}")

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
            "加入计划",
            "写入计划",
            "写进计划",
            "保存计划",
            "存入计划",
            "录入计划",
            "放入计划",
            "新增日程",
            "添加日程",
            "创建日程",
            "安排日程",
            "加入日程",
            "写入日程",
            "写进日程",
            "保存日程",
            "存入日程",
            "录入日程",
            "放入日程",
            "记入日程",
            "写到日程"
        )
        private val PLAN_ADD_VERBS = listOf(
            "新增",
            "添加",
            "创建",
            "安排",
            "编排",
            "写入",
            "写进",
            "保存",
            "存入",
            "录入",
            "放入",
            "落库",
            "记入",
            "写到"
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
    }
}
