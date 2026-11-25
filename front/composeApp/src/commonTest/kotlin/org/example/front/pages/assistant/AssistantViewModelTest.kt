package org.example.front.pages.assistant

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantConversationPage
import org.example.front.model.AssistantConversationSummary
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.SseStreamEvent
import org.example.front.pages.common.stream.StreamSessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AssistantViewModelTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `final reply with actions should be mounted to assistant message`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "reply": "ok",
                              "actions": [
                                {"type": "OPEN_PHOTO_SOLVER", "label": "Go Photo"}
                              ]
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("photo solve"))
        viewModel.dispatch(AssistantUiIntent.Send)
        val state = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }

        val lastAssistant = state.messages.last { it.role == AssistantRole.Assistant }
        assertTrue(lastAssistant.content.isNotBlank())
        assertEquals(1, lastAssistant.actions.size)
        assertEquals("OPEN_PHOTO_SOLVER", lastAssistant.actions.first().type)
    }

    @Test
    fun `should infer plan and target date actions from outgoing message`() {
        val actions = inferAssistantActionsFromOutgoing("请帮我新增计划并设置目标日，也想删除一个旧计划")
        val types = actions.map { it.type }

        assertTrue(types.contains("OPEN_PLAN_ADD"))
        assertTrue(types.contains("OPEN_PLAN_DELETE"))
        assertTrue(types.contains("OPEN_TARGET_DATE_EDITOR"))
    }

    @Test
    fun `cancelling send should cancel stream and ignore late completion`() = runBlocking {
        val streamStarted = CompletableDeferred<Unit>()
        val streamCancelled = CompletableDeferred<Unit>()
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, _ ->
                streamStarted.complete(Unit)
                try {
                    awaitCancellation()
                } finally {
                    streamCancelled.complete(Unit)
                }
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("请开始一个长任务"))
        viewModel.dispatch(AssistantUiIntent.Send)
        streamStarted.await()
        viewModel.awaitState { it.isSending && it.streamState == StreamSessionState.Connecting }

        viewModel.dispatch(AssistantUiIntent.Cancel)

        streamCancelled.await()
        val cancelled = viewModel.awaitState {
            !it.isSending && it.streamState == StreamSessionState.Cancelled
        }
        assertEquals(AssistantFlowState.Idle, cancelled.flowState)
        assertEquals("已取消本次协作", cancelled.statusMessage)
    }

    @Test
    fun `input required should expose an approval prompt without fallback`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "input_required",
                        runId = "run-1",
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "kind": "APPROVAL",
                              "prompt": "确认删除计划？",
                              "preview": {"title": "高数复盘"},
                              "sequenceNo": 2,
                              "expiresAt": "2026-11-22T10:00:00Z"
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            },
            fallbackHandler = { error("fallback should not be called for input_required") }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("删除高数复盘"))
        viewModel.dispatch(AssistantUiIntent.Send)
        val state = viewModel.awaitState { it.approvalPrompt != null && !it.isSending }

        val prompt = state.approvalPrompt
        assertEquals("run-1", prompt?.runId)
        assertEquals(2, prompt?.sequenceNo)
        assertEquals("确认删除计划？", prompt?.prompt)
    }

    @Test
    fun `approval tool mutation should refresh through ui effect`() = runBlocking {
        val approvalRequest = CompletableDeferred<Triple<String, Int, Boolean>>()
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "input_required",
                        runId = "run-tool",
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "kind": "APPROVAL",
                              "prompt": "确认创建计划？",
                              "preview": {"title": "今日复盘"},
                              "sequenceNo": 1
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            },
            streamApprovalHandler = { _, runId, sequenceNo, approved, onEvent ->
                approvalRequest.complete(Triple(runId, sequenceNo, approved))
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        runId = runId,
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "reply": "计划已创建。",
                              "agentsTrace": [
                                {
                                  "agentName": "plan_create_tool",
                                  "status": "SUCCESS",
                                  "summary": "created"
                                }
                              ]
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("创建一个今日计划"))
        viewModel.dispatch(AssistantUiIntent.Send)
        viewModel.awaitState { it.approvalPrompt?.runId == "run-tool" && !it.isSending }

        val refreshEffect = async {
            withTimeout(5_000) {
                viewModel.effects.first { it == AssistantUiEffect.RefreshAfterToolMutation }
            }
        }
        viewModel.dispatch(AssistantUiIntent.ResolveApproval(approved = true))

        val request = approvalRequest.await()
        assertEquals("run-tool", request.first)
        assertEquals(1, request.second)
        assertTrue(request.third)
        assertEquals(AssistantUiEffect.RefreshAfterToolMutation, refreshEffect.await())

        val state = viewModel.awaitState {
            it.approvalPrompt == null &&
                !it.isSending &&
                it.flowState == AssistantFlowState.Completed
        }
        assertNotNull(state.messages.lastOrNull { it.role == AssistantRole.Assistant })
        assertTrue(
            state.messages.last { it.role == AssistantRole.Assistant }
                .agentsTrace
                .any { it.agentName == "plan_create_tool" && it.status == "SUCCESS" }
        )
    }

    @Test
    fun `conversation browser switches renames and deletes conversations`() = runBlocking {
        val renamed = MutableStateFlow<String?>(null)
        val deleted = MutableStateFlow<String?>(null)
        val repository = FakeAssistantRepository(
            listConversationsHandler = {
                Result.success(
                    AssistantConversationPage(
                        items = listOf(
                            AssistantConversationSummary("conv-1", "线性代数", "IDLE"),
                            AssistantConversationSummary("conv-2", "英语阅读", "IDLE")
                        )
                    )
                )
            },
            loadConversationHistoryHandler = { _, conversationId ->
                Result.success(
                    listOf(
                        AssistantHistoryItem(
                            role = "assistant",
                            content = "历史-$conversationId"
                        )
                    )
                )
            },
            renameConversationHandler = { id, title ->
                renamed.value = "$id:$title"
                Result.success(Unit)
            },
            deleteConversationHandler = { id ->
                deleted.value = id
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.LoadConversations)
        viewModel.awaitState {
            it.conversations.size == 2 && it.activeConversationId == "conv-1"
        }

        viewModel.dispatch(AssistantUiIntent.SwitchConversation("conv-2"))
        viewModel.awaitState {
            it.activeConversationId == "conv-2" &&
                it.messages.lastOrNull()?.content == "历史-conv-2"
        }

        viewModel.dispatch(AssistantUiIntent.RenameConversation("conv-2", "英语阅读复盘"))
        viewModel.awaitState { state ->
            state.conversations.any { it.id == "conv-2" && it.title == "英语阅读复盘" }
        }
        assertEquals("conv-2:英语阅读复盘", renamed.value)

        viewModel.dispatch(AssistantUiIntent.DeleteConversation("conv-2"))
        viewModel.awaitState { state ->
            state.conversations.none { it.id == "conv-2" } &&
                state.activeConversationId == "conv-1" &&
                state.messages.lastOrNull()?.content == "历史-conv-1"
        }
        assertEquals("conv-2", deleted.value)
        assertFalse(viewModel.state.value.conversations.any { it.id == "conv-2" })
    }

    @Test
    fun `cold start restores pending approval metadata with real sequenceNo`() = runBlocking {
        val pending = org.example.front.model.AssistantPendingApproval(
            runId = "run-cold-1",
            sequenceNo = 4,
            toolName = "plan_generate",
            prompt = "请确认是否按预览创建学习计划。",
            preview = """{"goal":"高数冲刺"}""",
            expiresAt = "2026-11-25T15:30:00Z"
        )
        val repository = FakeAssistantRepository(
            listConversationsHandler = {
                Result.success(
                    AssistantConversationPage(
                        items = listOf(
                            AssistantConversationSummary(
                                id = "conv-cold",
                                title = "高数计划",
                                state = "WAITING_APPROVAL",
                                activeRunId = "run-cold-1"
                            )
                        )
                    )
                )
            },
            getConversationHandler = {
                Result.success(
                    AssistantConversationSummary(
                        id = "conv-cold",
                        title = "高数计划",
                        state = "WAITING_APPROVAL",
                        activeRunId = "run-cold-1",
                        pendingApproval = pending
                    )
                )
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.Initialize(refreshToken = 1L))
        val state = viewModel.awaitState { it.approvalPrompt != null }

        assertEquals("run-cold-1", state.approvalPrompt?.runId)
        assertEquals(4, state.approvalPrompt?.sequenceNo)
        assertEquals("请确认是否按预览创建学习计划。", state.approvalPrompt?.prompt)
        assertEquals("""{"goal":"高数冲刺"}""", state.approvalPrompt?.preview)
        assertEquals("2026-11-25T15:30:00Z", state.approvalPrompt?.expiresAt)
    }

    private suspend fun AssistantViewModel.awaitState(
        predicate: (AssistantPageUiState) -> Boolean
    ): AssistantPageUiState = withTimeout(5_000) {
        state.first(predicate)
    }
}

private class FakeAssistantRepository(
    private val historyHandler: suspend (Long) -> Result<List<AssistantHistoryItem>> = {
        Result.success(emptyList())
    },
    private val streamReplyHandler: suspend (
        AssistantChatRequest,
        suspend (SseStreamEvent) -> Unit
    ) -> Result<Unit> = { _, _ -> Result.success(Unit) },
    private val streamApprovalHandler: suspend (
        Long,
        String,
        Int,
        Boolean,
        suspend (SseStreamEvent) -> Unit
    ) -> Result<Unit> = { _, _, _, _, _ -> Result.success(Unit) },
    private val fallbackHandler: suspend (AssistantChatRequest) -> Result<AssistantChatResult> = {
        Result.failure(IllegalStateException("unused"))
    },
    private val listConversationsHandler: suspend (Long) -> Result<AssistantConversationPage> = {
        Result.success(AssistantConversationPage(emptyList()))
    },
    private val loadConversationHistoryHandler: suspend (
        Long,
        String
    ) -> Result<List<AssistantHistoryItem>> = { _, _ -> Result.success(emptyList()) },
    private val createConversationHandler: suspend (
        Long,
        String
    ) -> Result<AssistantConversationSummary> = { _, _ ->
        Result.failure(IllegalStateException("unused"))
    },
    private val renameConversationHandler: suspend (String, String) -> Result<Unit> = { _, _ ->
        Result.success(Unit)
    },
    private val deleteConversationHandler: suspend (String) -> Result<Unit> = {
        Result.success(Unit)
    },
    private val getConversationHandler: suspend (String) -> Result<AssistantConversationSummary> = {
        Result.failure(UnsupportedOperationException("unused"))
    }
) : AssistantRepository {
    override suspend fun getConversation(conversationId: String): Result<AssistantConversationSummary> =
        getConversationHandler(conversationId)
    override suspend fun loadHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        historyHandler(userId)

    override suspend fun streamReply(
        request: AssistantChatRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = streamReplyHandler(request, onEvent)

    override suspend fun streamApproval(
        userId: Long,
        runId: String,
        sequenceNo: Int,
        approved: Boolean,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = streamApprovalHandler(userId, runId, sequenceNo, approved, onEvent)

    override suspend fun fallbackReply(request: AssistantChatRequest): Result<AssistantChatResult> =
        fallbackHandler(request)

    override suspend fun listConversations(
        userId: Long,
        cursor: String?,
        limit: Int
    ): Result<AssistantConversationPage> =
        listConversationsHandler(userId)

    override suspend fun loadConversationHistory(
        userId: Long,
        conversationId: String
    ): Result<List<AssistantHistoryItem>> =
        loadConversationHistoryHandler(userId, conversationId)

    override suspend fun createConversation(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> =
        createConversationHandler(userId, title)

    override suspend fun renameConversation(conversationId: String, title: String): Result<Unit> =
        renameConversationHandler(conversationId, title)

    override suspend fun deleteConversation(conversationId: String): Result<Unit> =
        deleteConversationHandler(conversationId)
}
