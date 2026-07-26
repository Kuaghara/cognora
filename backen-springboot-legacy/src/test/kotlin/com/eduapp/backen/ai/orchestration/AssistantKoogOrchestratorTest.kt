package com.eduapp.backen.ai.orchestration

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.PlanPatchRequest
import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.dto.response.DeletePlanResponse
import com.eduapp.backen.dto.response.LearningSpaceResponse
import com.eduapp.backen.dto.response.ReciteArticleDto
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
import com.eduapp.backen.service.RecommendationService
import com.eduapp.backen.service.ReciteArticleGenerationResult
import com.eduapp.backen.service.ReciteArticleService
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import java.time.LocalDate
import java.time.LocalDateTime

class AssistantKoogOrchestratorTest {
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val aiStreamingGateway = mockk<AiStreamingGateway>()
    private val planService = mockk<PlanService>()
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val reciteArticleService = mockk<ReciteArticleService>()
    private val recommendationService = mockk<RecommendationService>()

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
        assertTrue(messagesSlot.captured.last().content.contains("计划读取"))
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
        assertTrue(messagesSlot.captured.last().content.contains("错题读取"))
    }

    @Test
    fun `should keep plan query as natural ai reply instead of tool first summary`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "我看了你这周的安排，当前任务不多，优先把未完成的复盘任务先收掉，再补新计划会更稳。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.listByWeek(2L, any()) } returns WeekPlansResponse(
            weekStart = "2026-03-16",
            weekEnd = "2026-03-22",
            tasks = listOf(
                StudyPlanResponse(
                    id = 202L,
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

        verify(exactly = 1) { deepSeekClient.chatTextWithMeta(any(), any()) }
        assertEquals("deepseek-chat", result.usedModel)
        assertTrue(result.output.answer.contains("优先把未完成的复盘任务先收掉"))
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
    fun `should preserve explicit title when writing into plan without quotes`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已写入计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 10021L,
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
                metadata = mapOf("rawMessage" to "请把AI_TOOL_PLAN_TITLE_TEST写入计划，日期2026-04-18")
            )
        )

        verify(exactly = 1) { planService.create(capture(requestSlot)) }
        assertEquals("AI_TOOL_PLAN_TITLE_TEST", requestSlot.captured.title)
        assertEquals(LocalDate.of(2026, 4, 18), requestSlot.captured.startDate)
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
    fun `should create sequential tasks from numbered weekly schedule output`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = """
                思路：先缓解积压任务，再逐步恢复节奏。
                1. “复试表达录音纠偏（60分钟）”：完成录音并纠正至少3处发音问题。
                2. “错题巩固（40分钟）”：整理英语写作与半球划分易错题。
                3. “机动复习（15分钟）”：回看今日错题并准备明日任务。
                结论：优先把高压任务拆成小步推进。
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1201L,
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

        val captured = mutableListOf<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val nextWeekStart = LocalDate.now()
            .with(java.time.DayOfWeek.MONDAY)
            .plusWeeks(1)
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "为我生成下周要进行的计划并添加到计划中")
            )
        )

        verify(exactly = 3) { planService.create(capture(captured)) }
        assertEquals(nextWeekStart, captured[0].startDate)
        assertEquals(nextWeekStart.plusDays(1), captured[1].startDate)
        assertEquals(nextWeekStart.plusDays(2), captured[2].startDate)
        assertTrue(captured.none { it.title.contains("复习计划-") })
        assertTrue(captured.none { it.title == "1234" })
        assertTrue(captured.any { it.title.contains("复试表达录音纠偏") || it.title.contains("复试表达") })
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && (it.status == "SUCCESS" || it.status == "PARTIAL") })
    }

    @Test
    fun `should create tomorrow tasks from generated numbered schedule instead of fallback title`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = """
                思路：先完成高优任务，再留一点机动时间。
                1. “英语阅读精读（40分钟）”：完成两篇阅读并整理错因。
                2. “政治主观题背诵（35分钟）”：背诵两组核心论述并自测。
                3. “错题复盘（20分钟）”：回看今晚易错题，记录明日提醒。
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1301L,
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

        val tomorrow = LocalDate.now().plusDays(1)
        val captured = mutableListOf<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "为我生成明天计划并添加到计划中")
            )
        )

        verify(exactly = 3) { planService.create(capture(captured)) }
        assertTrue(captured.all { it.startDate == tomorrow && it.endDate == tomorrow })
        assertTrue(captured.none { it.title.contains("复习计划-") })
        assertTrue(captured.any { it.title.contains("英语阅读精读") })
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && (it.status == "SUCCESS" || it.status == "PARTIAL") })
    }

    @Test
    fun `should create tomorrow tasks from natural language schedule output instead of fallback title`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "明天建议你先进行英语阅读精读，再完成政治主观题背诵，最后做错题复盘，整体按先难后易推进。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1302L,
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

        val tomorrow = LocalDate.now().plusDays(1)
        val captured = mutableListOf<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "为我生成明天计划并添加到计划中")
            )
        )

        verify(exactly = 3) { planService.create(capture(captured)) }
        assertTrue(captured.all { it.startDate == tomorrow && it.endDate == tomorrow })
        assertTrue(captured.none { it.title.contains("复习计划-") })
        assertTrue(captured.any { it.title.contains("英语阅读精读") })
        assertTrue(captured.any { it.title.contains("政治主观题背诵") })
        assertTrue(captured.any { it.title.contains("错题复盘") })
        assertTrue(result.agentsTrace.any { it.agent == "plan_create_tool" && (it.status == "SUCCESS" || it.status == "PARTIAL") })
    }

    @Test
    fun `should ignore existing plan recap and markdown summary in real assistant schedule output`() {
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = """
                已读取你的现有计划。明天（${LocalDate.now().plusDays(1)}）已有“复习计划-2026-04-01”待办，建议在此基础上，增加三项具体练习。

                ${LocalDate.now().plusDays(1)}：复习计划-2026-04-01
                ${LocalDate.now().plusDays(1)}：英语写作-完成一幅图画作文的段落结构分析
                ${LocalDate.now().plusDays(1)}：地理-根据给定北京时间推算发射时的半球与晨昏
                ${LocalDate.now().plusDays(1)}：语文/英语-背诵并默写指定段落，检查细节

                **思路**：围绕薄弱点设计具体任务。
                **步骤**：1. 完成现有复习计划。2. 依次进行三项专项练习。
                **结论**：明天计划共4项任务，覆盖全部薄弱环节。
                **建议**：专项练习后，花5分钟总结错误原因。
            """.trimIndent(),
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.listByDay(2L, any()) } returns listOf(
            StudyPlanResponse(
                id = 999L,
                userId = 2L,
                planType = "REVIEW",
                title = "复习计划-2026-04-01",
                startDate = LocalDate.now().plusDays(1).toString(),
                endDate = LocalDate.now().plusDays(1).toString(),
                isLongTerm = false,
                status = "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:00:00Z"
            )
        )
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 1303L,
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

        val tomorrow = LocalDate.now().plusDays(1)
        val captured = mutableListOf<com.eduapp.backen.dto.request.PlanCreateRequest>()
        val orchestrator = createOrchestrator()
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "为我生成明天计划并添加到计划中")
            )
        )

        verify(exactly = 3) { planService.create(capture(captured)) }
        assertTrue(captured.all { it.startDate == tomorrow && it.endDate == tomorrow })
        assertTrue(captured.none { it.title.contains("复习计划-") })
        assertTrue(captured.none { it.title == "复习计划" })
        assertTrue(captured.none { it.title.contains("思路") || it.title.contains("步骤") || it.title.contains("结论") })
        assertTrue(captured.any { it.title.contains("英语写作") })
        assertTrue(captured.any { it.title.contains("地理") })
        assertTrue(captured.any { it.title.contains("背诵并默写") })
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

        verify(atLeast = 1) { planService.listByWeek(2L, any()) }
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
    fun `should execute plan update tool when message modifies title and status`() {
        val orchestrator = createOrchestrator()
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已帮你调整计划。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { planService.listByWeek(2L, any()) } returns WeekPlansResponse(
            weekStart = "2026-03-16",
            weekEnd = "2026-03-22",
            tasks = listOf(
                StudyPlanResponse(
                    id = 88L,
                    userId = 2L,
                    planType = "REVIEW",
                    title = "英语阅读专项训练",
                    startDate = "2026-03-18",
                    endDate = "2026-03-18",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-16T10:00:00Z",
                    updatedAt = "2026-03-16T10:00:00Z"
                )
            )
        )
        val patchSlot = slot<PlanPatchRequest>()
        every { planService.patch(88L, capture(patchSlot)) } answers {
            val request = patchSlot.captured
            StudyPlanResponse(
                id = 88L,
                userId = request.userId,
                planType = request.planType ?: "REVIEW",
                title = request.title ?: "英语阅读专项训练",
                startDate = (request.startDate ?: LocalDate.of(2026, 3, 18)).toString(),
                endDate = (request.endDate ?: LocalDate.of(2026, 3, 18)).toString(),
                isLongTerm = request.isLongTerm ?: false,
                status = request.status ?: "PENDING",
                createdAt = "2026-03-16T10:00:00Z",
                updatedAt = "2026-03-16T10:05:00Z"
            )
        }

        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请把英语阅读专项训练改成英语阅读精读，并标记为已完成")
            )
        )

        verify(exactly = 1) { planService.patch(88L, any()) }
        assertEquals("英语阅读精读", patchSlot.captured.title)
        assertEquals("COMPLETED", patchSlot.captured.status)
        assertTrue(result.agentsTrace.any { it.agent == "plan_update_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should execute recite article create tool when message asks to generate recite article`() {
        val orchestrator = createOrchestrator()
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已为你生成并保存背诵文章。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { reciteArticleService.generateAndCreate(2L, any()) } returns ReciteArticleGenerationResult(
            article = ReciteArticleDto(
                id = 301L,
                userId = 2L,
                title = "考研英语长难句口述训练",
                content = "Scientific inquiry is rarely a straight path...",
                createdAt = "2026-03-16T10:00:00",
                updatedAt = "2026-03-16T10:00:00"
            ),
            sourceLabel = "AI整理生成",
            reciteReason = "适合练习长句停连和逻辑衔接。"
        )
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "给我生成一篇考研英语背诵文章")
            )
        )

        verify(exactly = 1) { reciteArticleService.generateAndCreate(2L, any()) }
        assertTrue(result.agentsTrace.any { it.agent == "recite_article_create_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should prefer tool first reply for recite article creation`() {
        val orchestrator = createOrchestrator()
        every { reciteArticleService.generateAndCreate(2L, any()) } returns ReciteArticleGenerationResult(
            article = ReciteArticleDto(
                id = 302L,
                userId = 2L,
                title = "考研英语观点表达训练",
                content = "Learning requires patience and continuous reflection.",
                createdAt = "2026-03-16T10:00:00",
                updatedAt = "2026-03-16T10:00:00"
            ),
            sourceLabel = "AI整理生成",
            reciteReason = "适合进行短句复述和观点表达训练。"
        )

        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "给我生成一篇考研英语背诵文章")
            )
        )

        verify(exactly = 1) { reciteArticleService.generateAndCreate(2L, any()) }
        verify(exactly = 0) { deepSeekClient.chatTextWithMeta(any(), any()) }
        assertTrue(result.output.answer.contains("已在当前空间新增背诵文章"))
        assertTrue(result.output.answer.contains("背诵检查页"))
        assertEquals("tool", result.usedModel)
    }

    @Test
    fun `should execute recommendation generate tool when message asks to generate recommendations`() {
        val orchestrator = createOrchestrator()
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "已根据你的错题生成推荐题。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )
        every { recommendationService.generateForWeakTags(2L, 3) } returns listOf(
            com.eduapp.backen.dto.response.RecommendationResponse(
                id = 701L,
                questionText = "已知一次函数 y=2x+1，求 x=3 时的函数值",
                knowledgeTag = "一次函数",
                reason = "针对代入求值错误做定向巩固",
                answerText = "参考答案：y=7。解析：把 x=3 代入 y=2x+1 即可。",
                priority = 4,
                createdAt = "2026-03-16T10:00:00Z"
            )
        )
        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "根据我最近错题生成推荐题")
            )
        )

        verify(exactly = 1) { recommendationService.generateForWeakTags(2L, 3) }
        assertTrue(result.agentsTrace.any { it.agent == "recommendation_generate_tool" && it.status == "SUCCESS" })
    }

    @Test
    fun `should prefer tool first reply for recommendation generation`() {
        val orchestrator = createOrchestrator()
        every { recommendationService.generateForWeakTags(2L, 3) } returns listOf(
            com.eduapp.backen.dto.response.RecommendationResponse(
                id = 702L,
                questionText = "请围绕长难句结构完成一句主干提取练习。",
                knowledgeTag = "英语-长难句",
                reason = "针对长难句主干识别薄弱点进行巩固",
                answerText = "参考答案：先找谓语，再定位从句和修饰成分。",
                priority = 4,
                createdAt = "2026-03-16T10:00:00Z"
            )
        )

        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "根据我最近错题生成推荐题")
            )
        )

        verify(exactly = 1) { recommendationService.generateForWeakTags(2L, 3) }
        verify(exactly = 0) { deepSeekClient.chatTextWithMeta(any(), any()) }
        assertTrue(result.output.answer.contains("已围绕"))
        assertTrue(result.output.answer.contains("AI推题页"))
        assertEquals("tool", result.usedModel)
    }

    @Test
    fun `should emit single complete delta for mutating tool stream replies`() {
        val orchestrator = createOrchestrator()
        every { recommendationService.generateForWeakTags(2L, 3) } returns listOf(
            com.eduapp.backen.dto.response.RecommendationResponse(
                id = 703L,
                questionText = "请完成一道长难句主干提取练习。",
                knowledgeTag = "英语-长难句",
                reason = "针对近期长难句理解错误进行巩固",
                answerText = "参考答案：先找谓语，再定位从句和修饰成分。",
                priority = 4,
                createdAt = "2026-03-16T10:00:00Z"
            )
        )

        val events = mutableListOf<StreamEnvelopeEvent>()
        val result = orchestrator.runStream(
            context = context(enableA2A = false).copy(streamEnabled = true),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "根据我最近错题生成推荐题")
            ),
            emit = { events += it },
            isCancelled = { false }
        )

        val finalDeltas = events.filter { event ->
            val payload = event.payload as? Map<*, *>
            event.eventName == "delta" && payload?.get("channel") == "final"
        }
        assertEquals(1, finalDeltas.size)
        val text = finalDeltas.first().payload
            ?.let { it as Map<*, *> }
            ?.get("text")
            ?.toString()
            .orEmpty()
        assertTrue(text.contains("已围绕"))
        assertTrue(text.contains("AI推题页"))
        assertEquals("tool", result.usedModel)
    }

    @Test
    fun `should prefer tool first reply for direct plan create`() {
        val orchestrator = createOrchestrator()
        every { planService.create(any()) } answers {
            val request = firstArg<com.eduapp.backen.dto.request.PlanCreateRequest>()
            com.eduapp.backen.dto.response.StudyPlanResponse(
                id = 10031L,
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

        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请把英语阅读精读写入计划，日期2026-04-18")
            )
        )

        verify(exactly = 1) { planService.create(any()) }
        verify(exactly = 0) { deepSeekClient.chatTextWithMeta(any(), any()) }
        assertTrue(result.output.answer.contains("已添加计划"))
        assertTrue(result.output.answer.contains("2026-04-18"))
        assertEquals("tool", result.usedModel)
    }

    @Test
    fun `should prefer tool first reply for direct plan delete`() {
        val orchestrator = createOrchestrator()
        every { planService.listByWeek(2L, any()) } returns WeekPlansResponse(
            weekStart = "2026-04-13",
            weekEnd = "2026-04-19",
            tasks = listOf(
                StudyPlanResponse(
                    id = 4201L,
                    userId = 2L,
                    planType = "REVIEW",
                    title = "英语阅读精读",
                    startDate = "2026-04-18",
                    endDate = "2026-04-18",
                    isLongTerm = false,
                    status = "PENDING",
                    createdAt = "2026-03-16T10:00:00Z",
                    updatedAt = "2026-03-16T10:00:00Z"
                )
            )
        )
        every { planService.delete(2L, 4201L) } returns DeletePlanResponse(
            deleted = true,
            id = 4201L
        )

        val result = orchestrator.runSync(
            context = context(enableA2A = false),
            input = AgentInput(
                module = "assistant",
                systemPrompt = "system",
                userPrompt = "prompt",
                metadata = mapOf("rawMessage" to "请删除计划英语阅读精读")
            )
        )

        verify(exactly = 1) { planService.delete(2L, 4201L) }
        verify(exactly = 0) { deepSeekClient.chatTextWithMeta(any(), any()) }
        assertTrue(result.output.answer.contains("已删除计划"))
        assertTrue(result.output.answer.contains("英语阅读精读"))
        assertEquals("tool", result.usedModel)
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
        every { planService.patch(any(), any()) } answers {
            val request = secondArg<PlanPatchRequest>()
            StudyPlanResponse(
                id = firstArg(),
                userId = request.userId,
                planType = request.planType ?: "REVIEW",
                title = request.title ?: "默认计划",
                startDate = (request.startDate ?: LocalDate.now()).toString(),
                endDate = (request.endDate ?: request.startDate ?: LocalDate.now()).toString(),
                isLongTerm = request.isLongTerm ?: false,
                status = request.status ?: "PENDING",
                createdAt = "2026-03-16T00:00:00Z",
                updatedAt = "2026-03-16T00:00:00Z"
            )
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
        every { reciteArticleService.generateAndCreate(any(), any()) } returns ReciteArticleGenerationResult(
            article = ReciteArticleDto(
                id = 5001L,
                userId = 2L,
                title = "默认背诵文章",
                content = "This default article is generated for orchestration tests.",
                createdAt = "2026-03-16T00:00:00",
                updatedAt = "2026-03-16T00:00:00"
            ),
            sourceLabel = "AI整理生成",
            reciteReason = "适合短时背诵演示。"
        )
        every { recommendationService.generateForWeakTags(any(), any()) } returns emptyList()

        return AssistantKoogOrchestrator(
            deepSeekClient = deepSeekClient,
            aiStreamingGateway = aiStreamingGateway,
            deepSeekProperties = DeepSeekProperties(apiKey = "demo-key", enableA2A = true),
            planService = planService,
            learningSpaceService = learningSpaceService,
            wrongBookRepository = wrongBookRepository,
            reciteArticleService = reciteArticleService,
            recommendationService = recommendationService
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
