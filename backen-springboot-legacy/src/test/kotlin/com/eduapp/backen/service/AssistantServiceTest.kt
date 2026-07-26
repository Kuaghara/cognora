package com.eduapp.backen.service

import com.eduapp.backen.ai.orchestration.AgentOutput
import com.eduapp.backen.ai.orchestration.AgentAction
import com.eduapp.backen.ai.orchestration.AgentExecutionTrace
import com.eduapp.backen.ai.orchestration.AssistantKoogOrchestrator
import com.eduapp.backen.ai.orchestration.AssistantOrchestrationResult
import com.eduapp.backen.ai.orchestration.StreamEnvelopeEvent
import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.repository.AssistantMessageRow
import com.eduapp.backen.repository.AssistantHistoryRepository
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.slot
import io.mockk.runs
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import java.time.LocalDateTime

class AssistantServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val deepSeekClient = mockk<DeepSeekClient>()
    private val aiStreamingGateway = mockk<AiStreamingGateway>()
    private val assistantKoogOrchestrator = mockk<AssistantKoogOrchestrator>()
    private val learningSpaceService = mockk<LearningSpaceService>()
    private val spaceAssistantPersonaService = mockk<SpaceAssistantPersonaService>()
    private val wrongBookRepository = mockk<WrongBookRepository>()
    private val recommendationRepository = mockk<RecommendationRepository>()
    private val assistantHistoryRepository = mockk<AssistantHistoryRepository>()

    @Test
    fun `should use unavailable reply when api key is missing`() {
        every { userRepository.ensureUser(any()) } just runs
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs

        val service = createService(
            properties = DeepSeekProperties(apiKey = "", enableKoogOrchestrator = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 1L, message = "hello", history = emptyList()))

        assertTrue(response.fromFallback)
        assertTrue(response.reply.contains("未获取到模型回复"))
    }

    @Test
    fun `should infer actions for natural intent phrases`() {
        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )

        val photo = service.inferActionsForMessage("我要拍照搜题")
        val recite = service.inferActionsForMessage("我要背诵检查")
        val wrongbook = service.inferActionsForMessage("我要复习错题")

        assertTrue(photo.any { it.type == "OPEN_PHOTO_SOLVER" })
        assertTrue(recite.any { it.type == "OPEN_RECITE_CHECK" })
        assertTrue(wrongbook.any { it.type == "OPEN_WRONGBOOK" })
    }

    @Test
    fun `should not infer photo action for review wording`() {
        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val actions = service.inferActionsForMessage("拍题后复盘该怎么做")
        assertFalse(actions.any { it.type == "OPEN_PHOTO_SOLVER" })
    }

    @Test
    fun `should infer plan add delete and target date actions`() {
        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )

        val planAdd = service.inferActionsForMessage("请帮我新增一个计划")
        val planDelete = service.inferActionsForMessage("删除这个计划")
        val targetDate = service.inferActionsForMessage("我要设置目标日")

        assertTrue(planAdd.any { it.type == "OPEN_PLAN_ADD" })
        assertTrue(planDelete.any { it.type == "OPEN_PLAN_DELETE" })
        assertTrue(targetDate.any { it.type == "OPEN_TARGET_DATE_EDITOR" })
    }

    @Test
    fun `should return orchestrator reply successfully`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "先审题并提取已知条件，再按步骤计算，最后回代验算避免粗心错误。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 120
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 2L, message = "how to solve", history = emptyList()))

        assertFalse(response.fromFallback)
        assertTrue(response.reply.contains("先审题并提取已知条件"))
        verify(exactly = 1) { assistantKoogOrchestrator.runSync(any(), any()) }
    }

    @Test
    fun `should keep reply short when user asks brief answer`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(
                answer = "第一步先梳理题干条件和关键词。第二步把考点对应到你最近错题里的薄弱标签。第三步给每个标签安排一个可执行的小任务并设置完成时限。第四步做完后复盘错误原因并写下避免同类错误的检查清单。第五步明天用同类题再验证一次。第六步把今天的易错点整理成三条可执行提醒。第七步把每条提醒和题型绑定，避免复盘后再次遗忘。第八步针对每条提醒各做一道小题，确保不是“看懂了但不会做”。第九步最后用一分钟口述今天的核心方法，强化检索记忆。"
            ),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 120
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 2L, message = "简短说下今天怎么复习", history = emptyList()))

        assertFalse(response.fromFallback)
        assertTrue(response.reply.length <= 180)
    }

    @Test
    fun `should skip heavy learning context query for non learning message`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "今天天气信息我无法查询，但可以继续学习规划。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 80
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        service.chat(AssistantChatRequest(userId = 2L, message = "今天天气怎么样", history = emptyList()))

        verify(exactly = 0) { wrongBookRepository.findByUser(any(), any()) }
        verify(exactly = 0) { wrongBookRepository.findByUser(any()) }
        verify(exactly = 0) { recommendationRepository.findByUser(any(), any()) }
        verify(exactly = 0) { recommendationRepository.findByUser(any()) }
    }

    @Test
    fun `should keep weather response neutral without forcing study tone`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "你的核心任务是回归复习主线，立即执行今日学习计划。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 80
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 2L, message = "今天天气怎么样", history = emptyList()))

        assertFalse(response.fromFallback)
        assertTrue(response.reply.contains("无法直接查询实时天气"))
        assertFalse(response.reply.contains("回归复习"))
    }

    @Test
    fun `should clear actions for light conversation message`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "建议查看天气应用。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 80,
            actions = listOf(
                AgentAction(type = "OPEN_PLAN_DELETE", label = "去删除计划"),
                AgentAction(type = "OPEN_TARGET_DATE_EDITOR", label = "去设置目标日")
            )
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 2L, message = "今天天气怎么样", history = emptyList()))

        assertTrue(response.actions.isEmpty())
    }

    @Test
    fun `should merge inferred actions for recite and wrongbook in chat response`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "建议先明确目标，再执行并复盘薄弱环节。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 120,
            actions = emptyList()
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val reciteResponse = service.chat(
            AssistantChatRequest(userId = 2L, message = "我要背诵检查", history = emptyList())
        )
        val wrongbookResponse = service.chat(
            AssistantChatRequest(userId = 2L, message = "我要复习错题", history = emptyList())
        )

        assertTrue(reciteResponse.actions.any { it.type == "OPEN_RECITE_CHECK" })
        assertTrue(wrongbookResponse.actions.any { it.type == "OPEN_WRONGBOOK" })
    }

    @Test
    fun `should filter orchestrator photo action for review wording`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "建议复盘错因并记录。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 120,
            actions = listOf(
                AgentAction(type = "OPEN_PHOTO_SOLVER", label = "去拍照搜题"),
                AgentAction(type = "OPEN_WRONGBOOK", label = "查看错题本")
            )
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 2L, message = "拍题后复盘该怎么做", history = emptyList()))

        assertFalse(response.actions.any { it.type == "OPEN_PHOTO_SOLVER" })
        assertTrue(response.actions.any { it.type == "OPEN_WRONGBOOK" })
    }

    @Test
    fun `should sanitize stored history with dedupe and shorter window`() {
        val now = LocalDateTime.now()
        val stored = listOf(
            AssistantMessageRow(1, 1, "user", "重复问题A", now.minusSeconds(9)),
            AssistantMessageRow(2, 1, "user", "重复问题A", now.minusSeconds(8)),
            AssistantMessageRow(3, 1, "assistant", "重复回答B", now.minusSeconds(7)),
            AssistantMessageRow(4, 1, "assistant", "重复回答B", now.minusSeconds(6)),
            AssistantMessageRow(5, 1, "user", "重复问题A", now.minusSeconds(5)),
            AssistantMessageRow(6, 1, "assistant", "重复回答B", now.minusSeconds(4)),
            AssistantMessageRow(7, 1, "user", "新问题C", now.minusSeconds(3)),
            AssistantMessageRow(8, 1, "assistant", "新回答D", now.minusSeconds(2)),
            AssistantMessageRow(9, 1, "user", "尾部问题E", now.minusSeconds(1)),
            AssistantMessageRow(10, 1, "assistant", "尾部回答F", now)
        )
        every { assistantHistoryRepository.findRecentByUser(1L, any()) } returns stored

        val sanitized = assistantLoadPromptHistory(
            userId = 1L,
            requestHistory = emptyList(),
            historyLimit = 10,
            assistantHistoryRepository = assistantHistoryRepository,
            useStoredHistory = true
        )

        assertTrue(sanitized.size <= 8)
        sanitized.zipWithNext().forEach { (a, b) ->
            assertFalse(a.role == b.role && a.content == b.content)
        }
    }

    @Test
    fun `should expose actions and agents trace from orchestrator`() {
        stubCommon()
        every { assistantKoogOrchestrator.runSync(any(), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "建议先拍照定位题型，再针对错因复盘。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = true,
            retryCount = 1,
            firstTokenMs = null,
            totalMs = 260,
            actions = listOf(
                AgentAction(type = "OPEN_PHOTO_SOLVER", label = "去拍照搜题"),
                AgentAction(type = "OPEN_WRONGBOOK", label = "查看错题本")
            ),
            agentsTrace = listOf(
                AgentExecutionTrace(agent = "Coordinator", status = "FALLBACK_SUCCESS", model = "deepseek-reasoner")
            )
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true, enableA2A = true)
        )
        val response = service.chat(AssistantChatRequest(userId = 8L, message = "我想拍照搜题", history = emptyList()))

        assertTrue(response.fromFallback)
        assertTrue(response.actions.any { it.type == "OPEN_PHOTO_SOLVER" })
        assertTrue(response.actions.any { it.type == "OPEN_WRONGBOOK" })
        assertTrue(response.agentsTrace.any { it.agent == "Coordinator" })
    }

    @Test
    fun `should pass custom persona into orchestration context`() {
        stubCommon()
        every { spaceAssistantPersonaService.getEffectiveForSpace(any(), any()) } returns AssistantPersonaProfile(
            assistantName = "冲刺教练A",
            assistantAvatarKey = "coach",
            assistantBio = "我会用冲刺节奏给出精确建议，先拆任务再盯执行闭环。",
            tone = "务实型",
            responseStyle = "步骤清晰",
            proactivePlan = true
        )
        val contextSlot = slot<com.eduapp.backen.ai.orchestration.OrchestrationContext>()
        every { assistantKoogOrchestrator.runSync(capture(contextSlot), any()) } returns AssistantOrchestrationResult(
            output = AgentOutput(answer = "先做高频项，再补弱项。"),
            usedModel = "deepseek-chat",
            fallbackOccurred = false,
            retryCount = 0,
            firstTokenMs = null,
            totalMs = 120
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true, enableA2A = true)
        )
        service.chat(AssistantChatRequest(userId = 8L, message = "帮我规划今天复习", history = emptyList()))

        val customSlot = contextSlot.captured.customAgentSlots.firstOrNull()
        assertTrue(customSlot != null && customSlot.enabled)
        assertEquals("assistant_persona", customSlot?.slotId)
        assertEquals("冲刺教练A", customSlot?.card?.get("assistantName"))
        assertEquals("我会用冲刺节奏给出精确建议，先拆任务再盯执行闭环。", customSlot?.card?.get("assistantBio"))
    }

    @Test
    fun `should stream token delta from orchestrator`() {
        stubCommon()
        every { assistantKoogOrchestrator.runStream(any(), any(), any(), any()) } answers {
            val emit = arg<(StreamEnvelopeEvent) -> Unit>(2)
            emit(StreamEnvelopeEvent.start(seq = 1, stage = "init", message = "started"))
            emit(StreamEnvelopeEvent.stage(seq = 2, stage = "route_model", message = "routing"))
            emit(
                StreamEnvelopeEvent.delta(
                    seq = 3,
                    stage = "answer",
                    delta = "First check known conditions, ",
                    payload = mapOf("field" to "content", "text" to "First check known conditions, ")
                )
            )
            emit(
                StreamEnvelopeEvent.delta(
                    seq = 4,
                    stage = "answer",
                    delta = "then solve step by step.",
                    payload = mapOf("field" to "content", "text" to "then solve step by step.")
                )
            )
            AssistantOrchestrationResult(
                output = AgentOutput(answer = "First check known conditions, then solve step by step."),
                usedModel = "deepseek-chat",
                fallbackOccurred = false,
                retryCount = 0,
                firstTokenMs = 100,
                totalMs = 800
            )
        }

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val deltas = mutableListOf<Pair<String, String>>()
        val response = service.chatStream(
            request = AssistantChatRequest(userId = 3L, message = "explain", history = emptyList()),
            onDelta = { field, text -> deltas += field to text },
            isCancelled = { false }
        )

        assertFalse(response.fromFallback)
        assertTrue(deltas.size >= 2)
        assertTrue(deltas.all { it.first == "content" })
        assertTrue(response.reply.contains("First check known conditions"))
    }

    @Test
    fun `should keep intent actions when orchestrator stream fallback triggered`() {
        stubCommon()
        every { assistantKoogOrchestrator.runStream(any(), any(), any(), any()) } throws RuntimeException("upstream timeout")

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true, enableA2A = true)
        )
        val events = mutableListOf<StreamEnvelopeEvent>()
        val response = service.chatStreamWithEnvelope(
            request = AssistantChatRequest(userId = 3L, message = "我想拍照搜题", history = emptyList()),
            emit = { event -> events += event },
            isCancelled = { false }
        )

        assertTrue(response.fromFallback)
        assertTrue(response.actions.any { it.type == "OPEN_PHOTO_SOLVER" })
        assertTrue(events.any { it.eventName == "delta" && it.stage == "fallback" })
    }

    @Test
    fun `should throw cancellation when client disconnected`() {
        stubCommon()
        every { assistantKoogOrchestrator.runStream(any(), any(), any(), any()) } answers {
            val emit = arg<(StreamEnvelopeEvent) -> Unit>(2)
            val isCancelled = arg<() -> Boolean>(3)
            emit(
                StreamEnvelopeEvent.delta(
                    seq = 1,
                    stage = "answer",
                    delta = "first chunk",
                    payload = mapOf("field" to "content", "text" to "first chunk")
                )
            )
            if (isCancelled()) {
                throw java.util.concurrent.CancellationException("client disconnected")
            }
            throw RuntimeException("timeout")
        }

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = true)
        )
        val deltas = mutableListOf<Pair<String, String>>()
        var cancelled = false
        assertFailsWith<java.util.concurrent.CancellationException> {
            service.chatStream(
                request = AssistantChatRequest(userId = 3L, message = "explain", history = emptyList()),
                onDelta = { field, text ->
                    deltas += field to text
                    cancelled = true
                },
                isCancelled = { cancelled }
            )
        }
        assertTrue(deltas.isNotEmpty())
    }

    @Test
    fun `should fallback to legacy deepseek path when orchestrator disabled`() {
        every { userRepository.ensureUser(any()) } just runs
        every { spaceAssistantPersonaService.getEffectiveForSpace(any(), any()) } returns AssistantPersonaProfile(
            assistantName = "学习教练",
            assistantAvatarKey = "coach",
            assistantBio = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。",
            tone = "鼓励型",
            responseStyle = "步骤清晰",
            proactivePlan = true
        )
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
        every { deepSeekClient.chatTextWithMeta(any(), any()) } returns DeepSeekCallResult(
            content = "先列出已知条件和未知量，再逐步计算并在最后进行结果校验。",
            model = "deepseek-chat",
            retryCount = 0,
            durationMs = 120
        )

        val service = createService(
            properties = DeepSeekProperties(apiKey = "demo-key", enableKoogOrchestrator = false)
        )
        val response = service.chat(AssistantChatRequest(userId = 5L, message = "legacy", history = emptyList()))

        assertFalse(response.fromFallback)
        assertTrue(response.reply.contains("先列出已知条件"))
        verify(exactly = 1) { deepSeekClient.chatTextWithMeta(any(), any()) }
    }

    private fun stubCommon() {
        every { userRepository.ensureUser(any()) } just runs
        every { learningSpaceService.requireActiveSpaceId(any()) } returns 1L
        every { spaceAssistantPersonaService.getEffectiveForSpace(any(), any()) } returns AssistantPersonaProfile(
            assistantName = "学习教练",
            assistantAvatarKey = "coach",
            assistantBio = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。",
            tone = "鼓励型",
            responseStyle = "步骤清晰",
            proactivePlan = true
        )
        every { wrongBookRepository.findByUser(any()) } returns emptyList()
        every { wrongBookRepository.findByUser(any(), any()) } returns emptyList()
        every { recommendationRepository.findByUser(any()) } returns emptyList()
        every { recommendationRepository.findByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.findRecentByUser(any(), any()) } returns emptyList()
        every { assistantHistoryRepository.saveTurn(any(), any(), any(), any()) } just runs
    }

    private fun createService(properties: DeepSeekProperties): AssistantService {
        return AssistantService(
            userRepository = userRepository,
            deepSeekClient = deepSeekClient,
            aiStreamingGateway = aiStreamingGateway,
            assistantKoogOrchestrator = assistantKoogOrchestrator,
            deepSeekProperties = properties,
            learningSpaceService = learningSpaceService,
            spaceAssistantPersonaService = spaceAssistantPersonaService,
            wrongBookRepository = wrongBookRepository,
            recommendationRepository = recommendationRepository,
            assistantHistoryRepository = assistantHistoryRepository
        )
    }
}
