package com.eduapp.backen.ai.orchestration

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.dto.response.DeletePlanResponse
import com.eduapp.backen.dto.response.LearningSpaceResponse
import com.eduapp.backen.dto.response.StudyPlanResponse
import com.eduapp.backen.dto.response.WeekPlansResponse
import com.eduapp.backen.integration.ai.AiStreamingChunk
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingRequest
import com.eduapp.backen.integration.ai.AiStreamingResult
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekErrorType
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.repository.WrongBookRow
import com.eduapp.backen.service.LearningSpaceService
import com.eduapp.backen.service.PlanService
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertTrue
import java.time.LocalDate
import java.time.LocalDateTime

class AssistantKoogOrchestratorTest {
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val aiStreamingGateway = mockk<AiStreamingGateway>()
    private val planService = mockk<PlanService>()
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val wrongBookRepository = mockk<WrongBookRepository>()

    @Test
    fun `should infer structured actions from intent keywords`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "先确认题目信息，再按步骤求解并复盘易错点。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "我想拍照搜题，也想背诵检查，还要看错题本")
            )
        )

        assertTrue(result.actions.any { it.type == "OPEN_PHOTO_SOLVER" })
        assertTrue(result.actions.any { it.type == "OPEN_RECITE_CHECK" })
        assertTrue(result.actions.any { it.type == "OPEN_WRONGBOOK" })
    }

    @Test
    fun `should infer plan add delete and target date actions from intent keywords`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "先确认目标，再补齐计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "帮我新增计划、删除旧计划，并设置目标日")
            )
        )

        assertTrue(result.actions.any { it.type == "OPEN_PLAN_ADD" })
        assertTrue(result.actions.any { it.type == "OPEN_PLAN_DELETE" })
        assertTrue(result.actions.any { it.type == "OPEN_TARGET_DATE_EDITOR" })
    }

    @Test
    fun `should execute plan query tool when message contains plan context`() {
        val messagesSlot = slot<List<com.eduapp.backen.integration.deepseek.DeepSeekMessage>>()
        every { deepSeekClient.chatTextWithMeta(capture(messagesSlot), any()) } returns DeepSeekCallResult(
            content = "这是你的计划概览。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.listByWeek(2L, any()) } returns WeekPlansResponse(
            weekStart = "2026-03-16",
            weekEnd = "2026-03-22",
            tasks = listOf(
                StudyPlanResponse(
                    id = 201L,
                    userId = 2L,
                    planType = "REVIEW",
                    title = "数学错题复盘",
                    startDate = "2026-03-18",
                    endDate = "2026-03-18",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-16T10:00:00Z",
                    updatedAt = "2026-03-16T10:00:00Z"
                )
            )
        )

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "帮我看看这周计划")
            )
        )

        verify(exactly = 1) { planService.listByWeek(2L, any()) }
        assertTrue(result.agentsTrace.any { it.agent == "plan_query_tool" && it.status == "SUCCESS" })
        assertTrue(messagesSlot.captured.last().content.contains("【工具读取结果】"))
        assertTrue(messagesSlot.captured.last().content.contains("plan_query_tool"))
    }

    @Test
    fun `should execute wrongbook query tool when message contains wrongbook intent`() {
        val messagesSlot = slot<List<com.eduapp.backen.integration.deepseek.DeepSeekMessage>>()
        every { deepSeekClient.chatTextWithMeta(capture(messagesSlot), any()) } returns DeepSeekCallResult(
            content = "我已经读取了你的错题。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "帮我看一下错题本")
            )
        )

        verify(exactly = 1) { wrongBookRepository.findByUser(2L, 1L) }
        assertTrue(result.agentsTrace.any { it.agent == "wrongbook_query_tool" && it.status == "SUCCESS" })
        assertTrue(messagesSlot.captured.last().content.contains("【工具读取结果】"))
        assertTrue(messagesSlot.captured.last().content.contains("wrongbook_query_tool"))
    }

    @Test
    fun `should execute plan create tool when message contains add intent`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已帮你创建计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1001L,
                userId = request.userId,
                planType = request.planType,
                title = request.title,
                startDate = request.startDate.toString(),
                endDate = request.endDate.toString(),
                isLongTerm = request.isLongTerm,
                status = "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        }

        val requestSlot = slot<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请新增计划：背诵《岳阳楼记》，日期2026-03-20")
            )
        )

        verify(exactly = 1) { planService.create(capture(requestSlot)) }
        assertTrue(requestSlot.captured.userId == 2L)
        assertTrue(requestSlot.captured.planType == "RECITE")
        assertTrue(requestSlot.captured.title.contains("背诵"))
        assertTrue(requestSlot.captured.startDate == LocalDate.of(2026, 3, 20))
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should execute plan create tool when message asks to write into plan`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已写入计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1002L,
                userId = request.userId,
                planType = request.planType,
                title = request.title,
                startDate = request.startDate.toString(),
                endDate = request.endDate.toString(),
                isLongTerm = request.isLongTerm,
                status = "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        }

        val requestSlot = slot<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "把今天英语复习写入计划中")
            )
        )

        verify(exactly = 1) { planService.create(capture(requestSlot)) }
        assertTrue(requestSlot.captured.userId == 2L)
        assertTrue(result.actions.any { it.type == "OPEN_PLAN_ADD" })
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should execute plan create tool when message asks to write into schedule`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已写入日程。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1003L,
                userId = request.userId,
                planType = request.planType,
                title = request.title,
                startDate = request.startDate.toString(),
                endDate = request.endDate.toString(),
                isLongTerm = request.isLongTerm,
                status = "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        }

        val requestSlot = slot<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "把今天数学刷题写入日程")
            )
        )

        verify(exactly = 1) { planService.create(capture(requestSlot)) }
        assertTrue(requestSlot.captured.userId == 2L)
        assertTrue(result.actions.any { it.type == "OPEN_PLAN_ADD" })
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should create multi day plan when date range is provided`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已按日期区间写入计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1004L,
                userId = request.userId,
                planType = request.planType,
                title = request.title,
                startDate = request.startDate.toString(),
                endDate = request.endDate.toString(),
                isLongTerm = request.isLongTerm,
                status = "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        }

        val requestSlot = slot<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请把英语复习写入计划，日期2026-03-20到2026-03-24")
            )
        )

        verify(exactly = 1) { planService.create(capture(requestSlot)) }
        assertTrue(requestSlot.captured.startDate == LocalDate.of(2026, 3, 20))
        assertTrue(requestSlot.captured.endDate == LocalDate.of(2026, 3, 24))
        assertTrue(requestSlot.captured.isLongTerm)
    }

    @Test
    fun `should create daily tasks from assistant output relative dates`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = """
                今天：数学提分与错题回顾
                明天：英语阅读专项训练
                后天：政治背诵与复盘
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1101L,
                userId = request.userId,
                planType = request.planType,
                title = request.title,
                startDate = request.startDate.toString(),
                endDate = request.endDate.toString(),
                isLongTerm = request.isLongTerm,
                status = "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        }

        val today = LocalDate.now()
        val captured = mutableListOf<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请先编排，再写入我的日程")
            )
        )

        verify(exactly = 3) { planService.create(capture(captured)) }
        assertTrue(captured.any { it.startDate == today && it.endDate == today })
        assertTrue(captured.any { it.startDate == today.plusDays(1) && it.endDate == today.plusDays(1) })
        assertTrue(captured.any { it.startDate == today.plusDays(2) && it.endDate == today.plusDays(2) })
        assertTrue(captured.all { !it.isLongTerm })
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && (it.status == "SUCCESS" || it.status == "PARTIAL") })
    }

    @Test
    fun `should execute plan delete tool when plan id is present`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已删除计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.delete(2L, 42L) } returns com.eduapp.backen.dto.response.DeletePlanResponse(
            deleted = true,
            id = 42L
        )

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请删除计划ID=42")
            )
        )

        verify(exactly = 1) { planService.delete(2L, 42L) }
        assertTrue(result.agentsTrace.any { it.agent == "plan_delete_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should skip plan delete when plan id missing`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "无法删除计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请帮我删除计划")
            )
        )

        verify(exactly = 0) { planService.delete(any(), any()) }
        assertTrue(result.agentsTrace.any { it.agent == "plan_delete_tool" && it.status == "SKIPPED" })
    }

    @Test
    fun `should execute plan delete by title keyword when id missing`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已删除对应计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        val orchestrator = createOrchestrator()
        every { planService.listByWeek(2L, any()) } returns WeekPlansResponse(
            weekStart = "2026-03-16",
            weekEnd = "2026-03-22",
            tasks = listOf(
                StudyPlanResponse(
                    id = 77L,
                    userId = 2L,
                    planType = "RECITE",
                    title = "背诵岳阳楼记",
                    startDate = "2026-03-18",
                    endDate = "2026-03-18",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-16T10:00:00Z",
                    updatedAt = "2026-03-16T10:00:00Z"
                )
            )
        )
        every { planService.delete(2L, 77L) } returns DeletePlanResponse(
            deleted = true,
            id = 77L
        )
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请删除计划《岳阳楼记》")
            )
        )

        verify(exactly = 2) { planService.listByWeek(2L, any()) }
        verify(exactly = 1) { planService.delete(2L, 77L) }
        assertTrue(result.agentsTrace.any { it.agent == "plan_delete_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should execute target date update with goal`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已更新目标日。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { learningSpaceService.current(2L) } returns LearningSpaceResponse(
            id = 1L,
            userId = 2L,
            name = "高考冲刺",
            templateType = "CUSTOM",
            goal = null,
            examDate = null,
            daysToExam = null,
            isActive = true,
            createdAt = "2026-03-01T00:00:00Z",
            updatedAt = "2026-03-16T00:00:00Z"
        )
        every { learningSpaceService.update(any(), any()) } answers {
            val request = secondArg<SpaceUpdateRequest>()
            LearningSpaceResponse(
                id = firstArg(),
                userId = request.userId,
                name = "高考冲刺",
                templateType = "CUSTOM",
                goal = request.goal,
                examDate = request.examDate?.toString(),
                daysToExam = 83,
                isActive = true,
                createdAt = "2026-03-01T00:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        }

        val requestSlot = slot<SpaceUpdateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "我的目标是考上重点高中，目标日2026-06-07")
            )
        )

        verify(exactly = 1) { learningSpaceService.update(1L, capture(requestSlot)) }
        assertTrue(requestSlot.captured.userId == 2L)
        assertTrue(requestSlot.captured.goal == "考上重点高中")
        assertTrue(requestSlot.captured.examDate == LocalDate.of(2026, 6, 7))
        assertTrue(result.agentsTrace.any { it.agent == "target_date_update_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should degrade to single agent when a2a role failed`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } answers {
            val messages = arg<List<com.eduapp.backen.integration.deepseek.DeepSeekMessage>>(0)
            val prompt = messages.last().content
            when {
                prompt.contains("解题员 Solver") -> DeepSeekCallResult(
                    content = null,
                    model = "deepseek-chat",
                    retryCount = 0,
                    durationMs = 100,
                    errorType = DeepSeekErrorType.SERVICE_UNAVAILABLE,
                    errorMessage = "upstream unavailable"
                )

                prompt.contains("反思员 Reviewer") -> DeepSeekCallResult(
                    content = "注意单位与符号方向，避免漏写步骤。",
                    model = "deepseek-chat",
                    retryCount = 0,
                    durationMs = 100
                )

                else -> DeepSeekCallResult(
                    content = "降级后可用答复：先审题并整理已知条件，再分步计算并验算。",
                    model = "deepseek-chat",
                    retryCount = 0,
                    durationMs = 150
                )
            }
        }

        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = true),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "我想拍照搜题")
            )
        )

        assertTrue(result.fallbackOccurred)
        assertTrue(result.output.answer.contains("降级后可用答复"))
        assertTrue(result.actions.any { it.type == "OPEN_PHOTO_SOLVER" })
    }

    @Test
    fun `should stream solver and reviewer agent deltas in a2a mode`() {
        every { aiStreamingGateway.streamText(any(), any(), any()) } answers {
            val request = arg<AiStreamingRequest>(0)
            val onChunk = arg<(AiStreamingChunk) -> Unit>(1)
            when {
                request.userPrompt.contains("你是解题员 Solver") -> {
                    onChunk(AiStreamingChunk(seq = 1, content = "先审题。"))
                    onChunk(AiStreamingChunk(seq = 2, content = "再列出已知条件。"))
                    AiStreamingResult(
                        content = "先审题。再列出已知条件。",
                        reasoning = "",
                        model = "deepseek-chat",
                        retryCount = 0,
                        firstDeltaMs = 40,
                        totalMs = 180
                    )
                }

                request.userPrompt.contains("你是反思员 Reviewer") -> {
                    onChunk(AiStreamingChunk(seq = 1, content = "注意单位换算。"))
                    AiStreamingResult(
                        content = "注意单位换算。",
                        reasoning = "",
                        model = "deepseek-chat",
                        retryCount = 0,
                        firstDeltaMs = 35,
                        totalMs = 140
                    )
                }

                else -> {
                    onChunk(AiStreamingChunk(seq = 1, content = "最终建议：按步骤完成并复盘易错点。"))
                    AiStreamingResult(
                        content = "最终建议：按步骤完成并复盘易错点。",
                        reasoning = "",
                        model = "deepseek-chat",
                        retryCount = 0,
                        firstDeltaMs = 55,
                        totalMs = 210
                    )
                }
            }
        }

        val orchestrator = createOrchestrator()
        val events = mutableListOf<StreamEnvelopeEvent>()
        val result = orchestrator.runStream(
            context = context(enableA2A = true).copy(
                streamEnabled = true,
                customAgentSlots = listOf(
                    CustomAgentSlot(
                        slotId = "assistant_persona",
                        enabled = true,
                        card = mapOf(
                            "assistantName" to "冲刺教练A",
                            "assistantBio" to "我会用冲刺节奏给出精确建议，先拆任务再盯执行闭环。"
                        )
                    )
                )
            ),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "我想拍照搜题")
            ),
            emit = { events += it },
            isCancelled = { false }
        )

        val hasSolverAgentDelta = events.any { event ->
            val payload = event.payload as? Map<*, *>
            event.eventName == "delta" &&
                payload?.get("channel") == "agent" &&
                payload["agentId"] == "solver"
        }
        val hasReviewerAgentDelta = events.any { event ->
            val payload = event.payload as? Map<*, *>
            event.eventName == "delta" &&
                payload?.get("channel") == "agent" &&
                payload["agentId"] == "reviewer"
        }
        val hasCustomCoachName = events.any { event ->
            val payload = event.payload as? Map<*, *>
            event.eventName == "delta" &&
                payload?.get("agentId") == "coach" &&
                payload["agentName"] == "冲刺教练A"
        }

        assertTrue(hasSolverAgentDelta)
        assertTrue(hasReviewerAgentDelta)
        assertTrue(hasCustomCoachName)
        assertTrue(result.output.answer.contains("最终建议"))
    }

    private fun createOrchestrator(): AssistantKoogOrchestrator {
        every { planService.create(any()) } answers {
            val request = firstArg<PlanCreateRequest>()
            StudyPlanResponse(
                id = 9000L,
                userId = request.userId,
                planType = request.planType,
                title = request.title,
                startDate = request.startDate.toString(),
                endDate = request.endDate.toString(),
                isLongTerm = request.isLongTerm,
                status = "PENDING",
                createdAt = "2026-03-16T00:00:00Z",
                updatedAt = "2026-03-16T00:00:00Z"
            )
        }
        every { planService.delete(any(), any()) } answers {
            DeletePlanResponse(deleted = true, id = secondArg())
        }
        every { planService.listByWeek(any(), any()) } returns WeekPlansResponse(
            weekStart = "2026-03-16",
            weekEnd = "2026-03-22",
            tasks = emptyList()
        )
        every { planService.listByDay(any(), any()) } returns emptyList()
        every { learningSpaceService.requireActiveSpaceId(any()) } returns 1L
        every { learningSpaceService.current(any()) } returns LearningSpaceResponse(
            id = 1L,
            userId = 2L,
            name = "默认学习空间",
            templateType = "CUSTOM",
            goal = "阶段目标",
            examDate = null,
            daysToExam = null,
            isActive = true,
            createdAt = "2026-03-01T00:00:00Z",
            updatedAt = "2026-03-16T00:00:00Z"
        )
        every { learningSpaceService.update(any(), any()) } answers {
            val request = secondArg<SpaceUpdateRequest>()
            LearningSpaceResponse(
                id = firstArg(),
                userId = request.userId,
                name = "默认学习空间",
                templateType = "CUSTOM",
                goal = request.goal,
                examDate = request.examDate?.toString(),
                daysToExam = 30,
                isActive = true,
                createdAt = "2026-03-01T00:00:00Z",
                updatedAt = "2026-03-16T00:00:00Z"
            )
        }
        every { wrongBookRepository.findByUser(any(), any()) } returns listOf(
            WrongBookRow(
                id = 3001L,
                spaceId = 1L,
                sourceType = "ANALYZE",
                questionText = "已知二次函数图像，求顶点坐标",
                wrongAnswer = "把对称轴算错了",
                correctAnswer = "先配方后取顶点",
                knowledgeTag = "二次函数",
                priority = 4,
                note = null,
                cleanedByAi = true,
                cleanConfidence = 92,
                errorCount = 2,
                updatedAt = LocalDateTime.of(2026, 3, 16, 10, 0)
            )
        )
        every { wrongBookRepository.findByUser(any()) } returns listOf(
            WrongBookRow(
                id = 3002L,
                spaceId = 1L,
                sourceType = "ANALYZE",
                questionText = "英语阅读主旨题失分",
                wrongAnswer = "只看首段判断主旨",
                correctAnswer = "结合段落主题句综合判断",
                knowledgeTag = "阅读理解",
                priority = 3,
                note = null,
                cleanedByAi = true,
                cleanConfidence = 90,
                errorCount = 1,
                updatedAt = LocalDateTime.of(2026, 3, 15, 9, 30)
            )
        )

        return AssistantKoogOrchestrator(
            deepSeekClient = deepSeekClient,
            aiStreamingGateway = aiStreamingGateway,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key", enableA2A = true),
            planService = planService,
            learningSpaceService = learningSpaceService,
            wrongBookRepository = wrongBookRepository
        )
    }

    private fun context(enableA2A: Boolean): OrchestrationContext {
        return OrchestrationContext(
            requestId = "req-1",
            userId = 2L,
            spaceId = 1L,
            modelPolicy = ModelPolicy(
                assistantPrimaryModel = "deepseek-chat",
                assistantFallbackModel = "deepseek-reasoner",
                enableKoogOrchestrator = true,
                enableA2A = enableA2A,
                enableMultiAgent = false
            ),
            streamEnabled = false,
            deadlineMs = System.currentTimeMillis() + 20_000,
            traceId = "trace-1"
        )
    }
}
