package com.eduapp.backen.ai.orchestration

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.request.PlanPatchRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.dto.response.StudyPlanResponse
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
import com.eduapp.backen.service.RecommendationService
import com.eduapp.backen.service.ReciteArticleService
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 助教协作编排（多角色）：
 * - 协调员负责路由、并发、超时与汇总；
 * - 解题员、复盘员、教练员三角色协同；
 * - 任一角色失败时自动降级到单体助教链路。
 */
@Component
class AssistantKoogOrchestrator(
    private val deepSeekClient: DeepSeekClient,
    private val aiStreamingGateway: AiStreamingGateway,
    private val deepSeekProperties: DeepSeekProperties,
    private val planService: PlanService,
    private val learningSpaceService: LearningSpaceService,
    private val wrongBookRepository: WrongBookRepository,
    private val reciteArticleService: ReciteArticleService,
    private val recommendationService: RecommendationService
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
        buildToolFirstReply(extractIntentText(input), traces)?.let { toolReply ->
            traces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(startNanos),
                message = "tool-first reply"
            )
            return AssistantOrchestrationResult(
                output = AgentOutput(answer = toolReply, nextAction = actions.firstOrNull()?.type),
                usedModel = "tool",
                fallbackOccurred = false,
                retryCount = 0,
                firstTokenMs = null,
                totalMs = elapsedMs(startNanos),
                actions = actions,
                agentsTrace = traces
            )
        }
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
        buildToolFirstReply(intentText, toolTraces)?.let { toolReply ->
            emit(
                StreamEnvelopeEvent.stage(
                    seq = seq.next(),
                    stage = "tool_invocations",
                    message = "tool-first reply",
                    payload = mapOf("tools" to toolTraces.map { it.agent })
                )
            )
            emit(
                StreamEnvelopeEvent.delta(
                    seq = seq.next(),
                    stage = "answer",
                    delta = toolReply,
                    payload = mapOf(
                        "channel" to "final",
                        "field" to "content",
                        "agentId" to "coach",
                        "agentName" to resolveCoachAgentName(context),
                        "text" to toolReply,
                        "stage" to "answer"
                    )
                )
            )
            traces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(startNanos),
                message = "tool-first reply"
            )
            return AssistantOrchestrationResult(
                output = AgentOutput(answer = toolReply, nextAction = actions.firstOrNull()?.type),
                usedModel = "tool",
                fallbackOccurred = false,
                retryCount = 0,
                firstTokenMs = 0,
                totalMs = elapsedMs(startNanos),
                actions = actions,
                agentsTrace = traces
            )
        }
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
        buildToolFirstReply(extractIntentText(input), traces)?.let { toolReply ->
            val localTraces = traces.toMutableList()
            localTraces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(startNanos),
                message = fallbackMessage ?: "tool-first reply"
            )
            return AssistantOrchestrationResult(
                output = AgentOutput(answer = toolReply, nextAction = actions.firstOrNull()?.type),
                usedModel = "tool",
                fallbackOccurred = forceFallbackFlag,
                retryCount = 0,
                firstTokenMs = null,
                totalMs = elapsedMs(startNanos),
                actions = actions,
                agentsTrace = localTraces
            )
        }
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
        buildToolFirstReply(extractIntentText(input), traces)?.let { toolReply ->
            val localTraces = traces.toMutableList()
            emitDelta(toolReply, "content")
            localTraces += AgentExecutionTrace(
                agent = ROLE_COORDINATOR,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(startNanos),
                message = fallbackMessage ?: "tool-first reply"
            )
            return AssistantOrchestrationResult(
                output = AgentOutput(answer = toolReply, nextAction = actions.firstOrNull()?.type),
                usedModel = "tool",
                fallbackOccurred = forceFallbackFlag,
                retryCount = 0,
                firstTokenMs = 0,
                totalMs = elapsedMs(startNanos),
                actions = actions,
                agentsTrace = localTraces
            )
        }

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
            if (shouldDeferPlanCreateUntilAssistantAnswer(text)) {
                traces += AgentExecutionTrace(
                    agent = TOOL_PLAN_CREATE,
                    status = "READY",
                    model = "tool",
                    durationMs = 0,
                    message = "awaiting assistant schedule output"
                )
            } else if (hasExplicitPlanDateHint(text)) {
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

        val shouldUpdate = (
            normalized.contains("修改计划") ||
            normalized.contains("更新计划") ||
            normalized.contains("调整计划") ||
            normalized.contains("修改日程") ||
            normalized.contains("更新日程") ||
            normalized.contains("调整日程") ||
            listOf("改成", "改为", "调整为", "标记为", "设为").any { normalized.contains(it) }
            )
        if (shouldUpdate) {
            traces += executePlanUpdateTool(context, text)
        }

        val shouldDelete = PLAN_DELETE_INTENT_KEYWORDS.any { normalized.contains(it) } ||
            (hasPlanningContext && PLAN_DELETE_VERBS.any { normalized.contains(it) })
        if (shouldDelete) {
            traces += executePlanDeleteTool(context, text)
        }

        if (TARGET_DATE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            traces += executeTargetDateUpdateTool(context, text)
        }

        if (RECITE_ARTICLE_CREATE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            traces += executeReciteArticleCreateTool(context, text)
        }

        if (RECOMMENDATION_GENERATE_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            traces += executeRecommendationGenerateTool(context)
        }

        return traces
    }

    private fun buildToolFirstReply(
        userPrompt: String,
        traces: List<AgentExecutionTrace>
    ): String? {
        if (traces.isEmpty()) return null
        if (traces.any { it.agent == TOOL_PLAN_CREATE && it.status == "READY" }) return null

        val normalized = userPrompt.lowercase()
        val updateTrace = traces.lastOrNull { it.agent == TOOL_PLAN_UPDATE }
        if (updateTrace != null) return formatMutatingToolReply(
            trace = updateTrace,
            successText = updateTrace.message ?: "已完成计划调整。",
            skippedText = "这次没有定位到唯一的计划，先说出计划标题或编号，我再继续修改。",
            failedText = "计划修改未成功，请换一种更明确的说法再试一次。"
        )

        val deleteTrace = traces.lastOrNull { it.agent == TOOL_PLAN_DELETE }
        if (deleteTrace != null) {
            val keyword = extractPlanDeleteKeyword(userPrompt)
            return formatMutatingToolReply(
                trace = deleteTrace,
                successText = keyword?.let { "已删除计划《$it》。如需我顺手补一条新计划，也可以直接说。" }
                    ?: "已删除指定计划。如需补新的安排，可以继续说具体内容。",
                skippedText = "这次没有定位到唯一的计划，先说出计划标题或编号，我再帮你删除。",
                failedText = "计划删除未成功，请稍后重试或换成更明确的计划名称。"
            )
        }

        val createTrace = traces.lastOrNull { it.agent == TOOL_PLAN_CREATE }
        if (createTrace != null && !shouldDeferPlanCreateUntilAssistantAnswer(userPrompt)) {
            val intent = parsePlanCreateIntent(userPrompt)
            val successText = when {
                createTrace.message?.contains("created=") == true -> {
                    val created = Regex("created=(\\d+)").find(createTrace.message.orEmpty())
                        ?.groupValues?.getOrNull(1)
                        ?.toIntOrNull() ?: 0
                    if (created > 1 || intent.endDate.isAfter(intent.startDate)) {
                        "已按你的要求写入${created}条计划，时间范围为${intent.startDate}至${intent.endDate}。"
                    } else {
                        "已添加计划《${intent.title}》，日期为${intent.startDate}。"
                    }
                }

                else -> "已添加计划《${intent.title}》，日期为${intent.startDate}。"
            }
            return formatMutatingToolReply(
                trace = createTrace,
                successText = "$successText 建议完成后及时标记状态，避免计划堆积。",
                skippedText = "还缺少明确的计划标题或日期，你补一句具体内容，我就能直接写入。",
                failedText = "计划写入未成功，请再说一次具体标题和日期。"
            )
        }

        val targetTrace = traces.lastOrNull { it.agent == TOOL_TARGET_DATE_UPDATE }
        if (targetTrace != null) {
            val goal = Regex("updated goal=([^\\s]+(?:\\s+[^\\s]+)*) examDate=").find(targetTrace.message.orEmpty())
                ?.groupValues?.getOrNull(1)
                ?.takeIf { it != "null" }
            val examDate = Regex("examDate=([^\\s]+)").find(targetTrace.message.orEmpty())
                ?.groupValues?.getOrNull(1)
                ?.takeIf { it != "null" }
            val successText = buildString {
                append("已更新当前学习空间的目标信息")
                if (!goal.isNullOrBlank() || !examDate.isNullOrBlank()) {
                    append("：")
                    if (!goal.isNullOrBlank()) append("目标为“").append(goal).append("”")
                    if (!goal.isNullOrBlank() && !examDate.isNullOrBlank()) append("，")
                    if (!examDate.isNullOrBlank()) append("目标日为").append(examDate)
                }
                append("。")
            }
            return formatMutatingToolReply(
                trace = targetTrace,
                successText = "$successText 接下来可以继续让我帮你按这个倒计时重排计划。",
                skippedText = "还缺少明确的目标内容或目标日期，你补全后我就能直接更新。",
                failedText = "目标信息更新未成功，请稍后重试。"
            )
        }

        val reciteTrace = traces.lastOrNull { it.agent == TOOL_RECITE_ARTICLE_CREATE }
        if (reciteTrace != null) {
            return formatMutatingToolReply(
                trace = reciteTrace,
                successText = "${reciteTrace.message} 现在可以直接去背诵检查页查看并开始练习。",
                skippedText = "这次没有成功生成背诵文章，你可以补充场景要求后再试一次。",
                failedText = "背诵文章生成未成功，请稍后再试。"
            )
        }

        val recommendationTrace = traces.lastOrNull { it.agent == TOOL_RECOMMENDATION_GENERATE }
        if (recommendationTrace != null) {
            return formatMutatingToolReply(
                trace = recommendationTrace,
                successText = "${recommendationTrace.message} 现在可以去AI推题页直接查看。",
                skippedText = "当前空间还没有可用的知识点标签，先补充错题或知识点后再生成推荐题。",
                failedText = "推荐题生成未成功，请稍后重试。"
            )
        }

        return null
    }

    private fun formatMutatingToolReply(
        trace: AgentExecutionTrace,
        successText: String,
        skippedText: String,
        failedText: String
    ): String {
        return when (trace.status) {
            "SUCCESS", "PARTIAL" -> successText
            "SKIPPED" -> skippedText
            else -> failedText
        }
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
        var implicitDateCursor = intent.startDate
        val isSingleDayWindow = !intent.endDate.isAfter(intent.startDate)

        val segments = normalizedAnswer
            .lineSequence()
            .flatMap { line -> line.split('；', ';').asSequence() }
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .toList()
        val hasExplicitScheduleSegments = segments.any(::isExplicitScheduleSegment)

        segments.forEachIndexed { index, segment ->
            if (shouldSkipPlanSegment(segment)) return@forEachIndexed
            if (hasExplicitScheduleSegments && !isExplicitScheduleSegment(segment)) return@forEachIndexed
            if (isSingleDayWindow && !looksLikeSequentialTaskSegment(segment)) {
                val narrativeTitles = extractNarrativeTaskTitles(segment)
                if (narrativeTitles.isNotEmpty()) {
                    narrativeTitles.forEach { title ->
                        drafts += PlanDraftEntry(
                            planType = resolvePlanType(title, intent.planType),
                            title = title,
                            date = intent.startDate
                        )
                    }
                    return@forEachIndexed
                }
            }
            val explicitDate = resolveDateFromSegment(segment, intent.startDate)
            val date = explicitDate ?: run {
                if (!looksLikeSequentialTaskSegment(segment)) return@forEachIndexed
                if (isSingleDayWindow) return@run intent.startDate
                val candidate = implicitDateCursor
                if (candidate.isAfter(intent.endDate)) return@forEachIndexed
                implicitDateCursor = implicitDateCursor.plusDays(1)
                candidate
            }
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
            .filterNot { isLowQualityPlanTitle(it.title, intent.title) }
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
        val quotedTitles = PLAN_TITLE_QUOTE_REGEX.findAll(segment)
            .map { it.groupValues.getOrNull(1).orEmpty() }
            .map { it.replace(Regex("（[^）]*）|\\([^)]*\\)"), "").trim() }
            .filter { it.isNotBlank() }
            .toList()
        if (quotedTitles.isNotEmpty()) {
            val preferred = if (quotedTitles.size >= 2) quotedTitles.last() else quotedTitles.first()
            return preferred.take(200)
        }

        extractTitleAfterLeadingDate(segment)?.let { return it.take(200) }

        val beforeColon = segment.substringBefore('：').substringBefore(':')
        val cleaned = beforeColon
            .replace(DATE_TOKEN_REGEX, "")
            .replace(RELATIVE_DAY_REGEX, "")
            .replace(DAY_INDEX_REGEX, "")
            .replace(DAY_INDEX_EN_REGEX, "")
            .replace(Regex("^[\\-•*\\d.、\\s]+"), "")
            .replace(Regex("^第\\s*\\d+\\s*项"), "")
            .replace(Regex("（[^）]*）|\\([^)]*\\)"), "")
            .trim(' ', '，', ',', '。', '；', ';', ':', '：', '-', '—')
            .take(200)
        if (cleaned.isNotBlank()) return cleaned
        return if (index <= 0) {
            "$fallbackTitle-$date".take(200)
        } else {
            "$fallbackTitle 第${index + 1}天".take(200)
        }
    }

    private fun extractTitleAfterLeadingDate(segment: String): String? {
        val explicitDatePrefix = Regex("^\\s*(?:今天|明天|后天|大后天|第\\s*\\d+\\s*天|day\\s*\\d+|(?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)\\s*[）)]?\\s*[:：]\\s*(.+)$", RegexOption.IGNORE_CASE)
        val remainder = explicitDatePrefix.find(segment)?.groupValues?.getOrNull(1)?.trim() ?: return null
        val title = remainder
            .substringBefore('：')
            .substringBefore(':')
            .replace(Regex("^[【\\[]"), "")
            .replace(Regex("[】\\]]$"), "")
            .replace(Regex("^[\\-•*\\d.、\\s]+"), "")
            .replace(Regex("（[^）]*）|\\([^)]*\\)"), "")
            .trim(' ', '，', ',', '。', '；', ';', ':', '：')
        return title.takeIf { it.isNotBlank() }
    }

    private fun extractNarrativeTaskTitles(segment: String): List<String> {
        val clauses = segment
            .replace(Regex("[*#`]+"), "")
            .split('，', ',', '；', ';', '。')
            .map { clause ->
                clause
                    .trim()
                    .replace(Regex("^(今天|明天|后天|大后天)"), "")
                    .replace(Regex("^((建议你|建议|可以|请|先|再|然后|最后|接着|同时|并且|并|进行|完成|做|安排|处理|复习|巩固|推进|开始)+)"), "")
                    .trim()
            }
            .filter { clause ->
                clause.isNotBlank() &&
                    clause.length in 2..30 &&
                    clause.none { it.isDigit() } &&
                    NARRATIVE_TASK_SKIP_PREFIXES.none { skip -> clause.startsWith(skip) } &&
                    NARRATIVE_TASK_SKIP_CONTAINS.none { skip -> clause.contains(skip) }
            }

        return clauses
            .map { clause ->
                clause
                    .replace(Regex("(整体按|按照).*$"), "")
                    .replace(Regex("(即可|就好|即可完成).*$"), "")
                    .trim(' ', '，', ',', '。', '；', ';', ':', '：')
            }
            .filter { it.isNotBlank() }
            .distinct()
            .take(4)
    }

    private fun isLowQualityPlanTitle(title: String, fallbackTitle: String): Boolean {
        val normalized = title.trim()
        if (normalized.isBlank()) return true
        if (normalized == "**") return true
        if (normalized.length <= 1) return true
        if (normalized == fallbackTitle) return true
        if (normalized.startsWith("$fallbackTitle-")) return true
        if (normalized.contains("$fallbackTitle-")) return true
        if (normalized.contains("原定") && normalized.contains("计划")) return true
        if (normalized.startsWith("执行原定")) return true
        if (normalized in GENERIC_PLAN_TITLES) return true
        return false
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

    private fun shouldDeferPlanCreateUntilAssistantAnswer(text: String): Boolean {
        val normalized = text.lowercase()
        val hasPlanningContext = normalized.contains("计划") || normalized.contains("日程")
        val hasGenerateIntent = PLAN_GENERATE_INTENT_KEYWORDS.any { normalized.contains(it) }
        val hasConcreteTitle = PLAN_TITLE_AFTER_COLON_REGEX.containsMatchIn(text) ||
            PLAN_TITLE_QUOTE_REGEX.containsMatchIn(text)
        return hasPlanningContext && hasGenerateIntent && !hasConcreteTitle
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
        val tasks = loadPlanCandidates(context, parseDateFromText(text))
        val matched = tasks.filter { task ->
            val title = task.title.trim()
            title.contains(keyword, ignoreCase = true) || keyword.contains(title, ignoreCase = true)
        }
        return if (matched.size == 1) matched.first().id else null
    }

    private fun executePlanUpdateTool(context: OrchestrationContext, text: String): AgentExecutionTrace {
        val started = System.nanoTime()
        val target = resolvePlanUpdateTarget(context, text)
            ?: return AgentExecutionTrace(
                agent = TOOL_PLAN_UPDATE,
                status = "SKIPPED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "plan target missing or ambiguous"
            )
        val patch = buildPlanPatchRequest(context.userId, text)
        if (
            patch.title == null &&
            patch.startDate == null &&
            patch.endDate == null &&
            patch.planType == null &&
            patch.status == null
        ) {
            return AgentExecutionTrace(
                agent = TOOL_PLAN_UPDATE,
                status = "SKIPPED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "no supported patch fields parsed"
            )
        }

        return runCatching {
            val updated = planService.patch(target.id, patch)
            val changes = buildList {
                patch.title?.takeIf { it.isNotBlank() }?.let { add("标题改为“$it”") }
                patch.startDate?.let { add("日期调整到$it") }
                patch.planType?.let { add("类型切换为${resolvePlanTypeLabel(it)}") }
                patch.status?.let { add("状态更新为${resolvePlanStatusLabel(it)}") }
            }.joinToString("，")
            AgentExecutionTrace(
                agent = TOOL_PLAN_UPDATE,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "已调整计划“${updated.title}”${if (changes.isNotBlank()) "，$changes" else ""}"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_PLAN_UPDATE,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun resolvePlanUpdateTarget(context: OrchestrationContext, text: String): StudyPlanResponse? {
        val explicitId = extractPlanId(text)
        val tasks = loadPlanCandidates(context, parseDateFromText(text))
        if (explicitId != null) {
            return tasks.firstOrNull { it.id == explicitId }
        }

        val keyword = extractPlanUpdateKeyword(text) ?: return null
        val matched = tasks.filter { task ->
            val title = task.title.trim()
            title.contains(keyword, ignoreCase = true) || keyword.contains(title, ignoreCase = true)
        }
        return matched.singleOrNull()
    }

    private fun loadPlanCandidates(
        context: OrchestrationContext,
        anchorDate: LocalDate?
    ): List<StudyPlanResponse> {
        val weekStarts = linkedSetOf(startOfWeek(LocalDate.now()))
        anchorDate?.let { weekStarts += startOfWeek(it) }
        val base = anchorDate ?: LocalDate.now()
        repeat(PLAN_LOOKUP_FUTURE_WEEKS) { offset ->
            weekStarts += startOfWeek(base).plusWeeks(offset.toLong())
        }
        return weekStarts.flatMap { weekStart ->
            runCatching { planService.listByWeek(context.userId, weekStart).tasks }.getOrDefault(emptyList())
        }.distinctBy { it.id }
    }

    private fun buildPlanPatchRequest(userId: Long, text: String): PlanPatchRequest {
        val normalized = text.lowercase()
        val parsedDate = parseDateFromText(text)
        val parsedType = when {
            RECITE_INTENT_KEYWORDS.any { normalized.contains(it) } -> "RECITE"
            PHOTO_INTENT_KEYWORDS.any { normalized.contains(it) } -> "PHOTO"
            normalized.contains("复盘") || normalized.contains("精读") || normalized.contains("复习") -> "REVIEW"
            else -> null
        }
        val parsedStatus = when {
            normalized.contains("已完成") || normalized.contains("完成了") || normalized.contains("标记完成") || normalized.contains("改成完成") -> "COMPLETED"
            normalized.contains("取消") || normalized.contains("作废") -> "CANCELLED"
            normalized.contains("待办") || normalized.contains("未完成") || normalized.contains("改回未完成") -> "PENDING"
            else -> null
        }
        val parsedTitle = extractUpdatedPlanTitle(text)

        return PlanPatchRequest(
            userId = userId,
            planType = parsedType,
            title = parsedTitle,
            startDate = parsedDate,
            endDate = parsedDate,
            isLongTerm = parsedDate?.let { false },
            status = parsedStatus
        )
    }

    private fun executeReciteArticleCreateTool(context: OrchestrationContext, text: String): AgentExecutionTrace {
        val started = System.nanoTime()
        return runCatching {
            val result = reciteArticleService.generateAndCreate(context.userId, text)
            AgentExecutionTrace(
                agent = TOOL_RECITE_ARTICLE_CREATE,
                status = "SUCCESS",
                model = "tool",
                durationMs = elapsedMs(started),
                message = "已在当前空间新增背诵文章“${result.article.title}”，来源为${result.sourceLabel}，${result.reciteReason}"
            )
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_RECITE_ARTICLE_CREATE,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
    }

    private fun executeRecommendationGenerateTool(context: OrchestrationContext): AgentExecutionTrace {
        val started = System.nanoTime()
        return runCatching {
            val rows = recommendationService.generateForWeakTags(context.userId, 3)
            if (rows.isEmpty()) {
                AgentExecutionTrace(
                    agent = TOOL_RECOMMENDATION_GENERATE,
                    status = "SKIPPED",
                    model = "tool",
                    durationMs = elapsedMs(started),
                    message = "当前空间暂无可生成的推荐题"
                )
            } else {
                AgentExecutionTrace(
                    agent = TOOL_RECOMMENDATION_GENERATE,
                    status = "SUCCESS",
                    model = "tool",
                    durationMs = elapsedMs(started),
                    message = "已围绕“${rows.first().knowledgeTag}”生成${rows.size}道推荐题，首题为“${rows.first().questionText.take(22)}”"
                )
            }
        }.getOrElse { error ->
            AgentExecutionTrace(
                agent = TOOL_RECOMMENDATION_GENERATE,
                status = "FAILED",
                model = "tool",
                durationMs = elapsedMs(started),
                message = error.message ?: error.javaClass.simpleName
            )
        }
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
        val nextWeekStart = if (NEXT_WEEK_INTENT_KEYWORDS.any { normalized.contains(it) }) {
            startOfWeek(LocalDate.now()).plusDays(7)
        } else {
            null
        }
        val startDate = range?.first ?: parseDateFromText(text) ?: nextWeekStart ?: LocalDate.now()
        val rangeEndDate = range?.second ?: parseEndDateFromText(text, startDate)
        val rollingDays = parsePlanWindowDays(text)
        val weekHintEndDate = when {
            THIS_WEEK_INTENT_KEYWORDS.any { normalized.contains(it) } -> startOfWeek(startDate).plusDays(6)
            NEXT_WEEK_INTENT_KEYWORDS.any { normalized.contains(it) } -> startOfWeek(startDate).plusDays(6)
            else -> null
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
        val fromVerbPhrase = PLAN_TITLE_BY_VERB_REGEX.find(text)?.groupValues?.getOrNull(1)
        val raw = fromColon ?: fromQuote ?: fromVerbPhrase ?: ""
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

    private fun shouldSkipPlanSegment(segment: String): Boolean {
        val normalized = segment
            .replace(Regex("^[\\-•*\\d.、\\s]+"), "")
            .replace("*", "")
            .trim()
        if (normalized.isBlank()) return true
        return SKIPPED_PLAN_SEGMENT_PREFIXES.any { normalized.startsWith(it) }
    }

    private fun looksLikeSequentialTaskSegment(segment: String): Boolean {
        val normalized = segment.trim()
        return Regex("^[\\-•*\\d]+[.、)]").containsMatchIn(normalized) ||
            PLAN_TITLE_QUOTE_REGEX.containsMatchIn(normalized) ||
            normalized.contains('：') ||
            normalized.contains(':')
    }

    private fun isExplicitScheduleSegment(segment: String): Boolean {
        return EXPLICIT_SCHEDULE_SEGMENT_REGEX.containsMatchIn(segment.trim())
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

    private fun extractPlanUpdateKeyword(text: String): String? {
        val fromQuote = PLAN_TITLE_QUOTE_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.trim()
            ?.takeIf { it.length in 2..80 }
        if (!fromQuote.isNullOrBlank()) return fromQuote

        val raw = Regex("(?:把|将|把计划|将计划)?\\s*([^，。,；;\\n]+?)\\s*(?:改成|改为|调整为|调整到|标记为|设为)")
            .find(text)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim(' ', '，', ',', '。', '；', ';', ':', '：')
            ?: return null
        val cleaned = raw
            .removePrefix("请")
            .removePrefix("帮我")
            .removePrefix("帮忙")
            .removePrefix("把计划")
            .removePrefix("将计划")
            .removePrefix("把")
            .removePrefix("将")
            .trim()
        if (cleaned.length !in 2..80) return null
        if (cleaned.all { it.isDigit() }) return null
        if (cleaned.contains("计划") && cleaned.length <= 3) return null
        return cleaned
    }

    private fun extractUpdatedPlanTitle(text: String): String? {
        val raw = Regex("(?:改成|改为|调整为)\\s*([^，。,；;\\n]+)")
            .find(text)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?: return null
        val cleaned = raw
            .replace(Regex("(并|然后|再)标记为.*$"), "")
            .replace(Regex("(并|然后|再)改到.*$"), "")
            .replace(Regex("(并|然后|再)调整到.*$"), "")
            .trim(' ', '，', ',', '。', '；', ';', ':', '：')
        if (cleaned.isBlank()) return null
        if (cleaned.length !in 2..80) return null
        if (
            cleaned.contains("已完成") ||
            cleaned.contains("未完成") ||
            cleaned.contains("待办") ||
            cleaned.contains("取消") ||
            cleaned.contains("作废") ||
            DATE_TOKEN_REGEX.containsMatchIn(cleaned)
        ) {
            return null
        }
        return cleaned.take(200)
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
            .mapNotNull(::formatToolContextLine)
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
                append("请优先依据以上工具结果回答。若工具已执行，请先用一句自然中文说明你刚刚完成了什么，再给出下一步建议；不要直接复述工具名或英文状态。若数据为空请明确说明。")
            }
            if (requiresScheduleOutput) {
                val planIntent = parsePlanCreateIntent(extractIntentText(input))
                append("\n\n")
                append("【写入计划格式要求】\n")
                append("只输出可直接写入计划的任务清单，不要输出思路、步骤、结论、Markdown。\n")
                if (planIntent.startDate == planIntent.endDate) {
                    append("用户已指定日期为${planIntent.startDate}，只输出这一天的2~4条任务。\n")
                    append("每行格式固定为：${planIntent.startDate}：任务标题。\n")
                } else {
                    append("请严格只输出 ${planIntent.startDate} 到 ${planIntent.endDate} 的任务。\n")
                    append("每行格式固定为：YYYY-MM-DD：任务标题。\n")
                }
                append("任务标题要具体，不要写“集中攻克三个薄弱点”这类概括句。")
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

    private fun formatToolContextLine(trace: AgentExecutionTrace): String? {
        val message = trace.message?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val label = when (trace.agent) {
            TOOL_PLAN_QUERY -> "计划读取"
            TOOL_WRONGBOOK_QUERY -> "错题读取"
            TOOL_PLAN_UPDATE -> "计划调整"
            TOOL_TARGET_DATE_UPDATE -> "目标更新"
            TOOL_RECITE_ARTICLE_CREATE -> "背诵文章新增"
            TOOL_RECOMMENDATION_GENERATE -> "推荐题生成"
            else -> trace.agent
        }
        return "$label：$message"
    }

    private fun resolvePlanTypeLabel(planType: String): String {
        return when (planType.uppercase()) {
            "RECITE" -> "背诵"
            "PHOTO" -> "拍题"
            "REVIEW" -> "复盘"
            else -> planType
        }
    }

    private fun resolvePlanStatusLabel(status: String): String {
        return when (status.uppercase()) {
            "COMPLETED" -> "已完成"
            "PENDING" -> "待完成"
            "CANCELLED" -> "已取消"
            else -> status
        }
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
        private const val TOOL_RECITE_ARTICLE_CREATE = "recite_article_create_tool"
        private const val TOOL_RECOMMENDATION_GENERATE = "recommendation_generate_tool"
        private const val DEFAULT_TARGET_GOAL = "阶段冲刺目标"
        private const val TOOL_CONTEXT_MARKER = "【工具读取结果】"
        private const val MAX_AUTO_PLAN_CREATE_COUNT = 14
        private const val PLAN_LOOKUP_FUTURE_WEEKS = 8
        private const val PSEUDO_STREAM_CHUNK_SIZE = 28
        private val TOOL_CONTEXT_AGENTS = setOf(
            TOOL_PLAN_QUERY,
            TOOL_WRONGBOOK_QUERY,
            TOOL_PLAN_UPDATE,
            TOOL_TARGET_DATE_UPDATE,
            TOOL_RECITE_ARTICLE_CREATE,
            TOOL_RECOMMENDATION_GENERATE
        )

        private val PLAN_TITLE_AFTER_COLON_REGEX = Regex("计划\\s*[:：]\\s*([^，。,；;\\n]+)")
        private val PLAN_TITLE_QUOTE_REGEX = Regex("[“\"《]([^”\"》]+)[”\"》]")
        private val PLAN_TITLE_BY_VERB_REGEX = Regex(
            "(?:把|将)\\s*([A-Za-z0-9_\\-\\u4e00-\\u9fa5]{2,80})\\s*(?:写入|写进|加入|放入|存入|录入|记入|写到)\\s*(?:计划|日程)"
        )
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
        private val EXPLICIT_SCHEDULE_SEGMENT_REGEX = Regex(
            "^\\s*(?:今天|明天|后天|大后天|第\\s*\\d+\\s*天|day\\s*\\d+|(?:\\d{4}[年\\-/.])?\\d{1,2}[月\\-/.]\\d{1,2}日?)\\s*[）)]?\\s*[:：]",
            RegexOption.IGNORE_CASE
        )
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
        private val PLAN_GENERATE_INTENT_KEYWORDS = listOf(
            "生成",
            "编排",
            "安排一下",
            "安排一份",
            "给我安排",
            "为我安排",
            "帮我安排"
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
        private val THIS_WEEK_INTENT_KEYWORDS = listOf("本周", "这周", "本星期", "这星期")
        private val NEXT_WEEK_INTENT_KEYWORDS = listOf("下周", "下一周", "下星期", "下一星期")
        private val SKIPPED_PLAN_SEGMENT_PREFIXES = listOf(
            "思路",
            "步骤",
            "结论",
            "学习计划建议",
            "学习建议",
            "说明",
            "总结",
            "建议"
        )
        private val NARRATIVE_TASK_SKIP_PREFIXES = listOf(
            "整体",
            "保持",
            "注意",
            "建议",
            "安排",
            "推进",
            "优先"
        )
        private val NARRATIVE_TASK_SKIP_CONTAINS = listOf(
            "已读取",
            "已有",
            "待办",
            "基础上",
            "标签",
            "增加",
            "现有计划"
        )
        private val GENERIC_PLAN_TITLES = setOf(
            "复习计划",
            "学习计划",
            "今日计划",
            "明天计划",
            "专项练习",
            "巩固练习"
        )
        private val RECITE_ARTICLE_CREATE_INTENT_KEYWORDS = listOf(
            "生成背诵文章",
            "添加背诵文章",
            "新增背诵文章",
            "来一篇背诵文章",
            "生成一篇背诵",
            "背诵素材",
            "背诵文章"
        )
        private val RECOMMENDATION_GENERATE_INTENT_KEYWORDS = listOf(
            "生成推荐题",
            "生成推题",
            "AI推题",
            "自动推题",
            "推荐题",
            "根据错题生成题目",
            "根据我最近错题生成推荐题"
        )
    }
}
