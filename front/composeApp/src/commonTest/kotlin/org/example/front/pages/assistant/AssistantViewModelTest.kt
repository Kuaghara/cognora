package org.example.front.pages.assistant

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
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
import org.example.front.model.AssistantPendingApproval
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

        val refreshEffect = async(start = CoroutineStart.UNDISPATCHED) {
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

    @Test
    fun `explicit cancel invokes backend cancelRun with tracked runId`() = runBlocking {
        val streamStarted = CompletableDeferred<Unit>()
        val cancelledRunId = CompletableDeferred<String>()
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "start",
                        runId = "run-active-42",
                        seq = 1L
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        runId = "run-active-42",
                        seq = 2L,
                        field = "reply",
                        delta = "部分生成"
                    )
                )
                streamStarted.complete(Unit)
                awaitCancellation()
            },
            cancelRunHandler = { runId ->
                cancelledRunId.complete(runId)
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("帮我写一份复习提纲"))
        viewModel.dispatch(AssistantUiIntent.Send)
        streamStarted.await()
        viewModel.awaitState { it.activeRunId == "run-active-42" && it.lastEventSeq == 2L }

        viewModel.dispatch(AssistantUiIntent.Cancel)

        assertEquals("run-active-42", withTimeout(5_000) { cancelledRunId.await() })
        val settled = viewModel.awaitState {
            !it.isSending && it.streamState == StreamSessionState.Cancelled
        }
        assertEquals(null, settled.activeRunId)
        assertEquals(0L, settled.lastEventSeq)
    }

    @Test
    fun `detach preserves runId and seq without cancelling backend and reconnect overwrites bubble on final`() = runBlocking {
        val streamStarted = CompletableDeferred<Unit>()
        val reconnectArgs = CompletableDeferred<Pair<String, Long>>()
        var cancelCalls = 0
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "start",
                        runId = "run-detach-1",
                        seq = 1L
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        runId = "run-detach-1",
                        seq = 5L,
                        field = "reply",
                        delta = "前半段内容"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "heartbeat",
                        runId = "run-detach-1",
                        seq = 99L
                    )
                )
                streamStarted.complete(Unit)
                awaitCancellation()
            },
            streamRunHandler = { runId, afterSeq, onEvent ->
                reconnectArgs.complete(runId to afterSeq)
                onEvent(
                    SseStreamEvent(
                        event = "stage",
                        runId = runId,
                        seq = 0L,
                        stage = "resyncing"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = runId,
                        seq = 18L,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "event": "final",
                              "runId": "run-detach-1",
                              "seq": 18,
                              "result": {
                                "reply": "完整无缺的最终正文内容"
                              }
                            }
                            """.trimIndent()
                        )
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        runId = runId,
                        seq = 19L,
                        done = true
                    )
                )
                Result.success(Unit)
            },
            cancelRunHandler = {
                cancelCalls += 1
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("分析高数错题"))
        viewModel.dispatch(AssistantUiIntent.Send)
        streamStarted.await()
        viewModel.awaitState { it.activeRunId == "run-detach-1" && it.lastEventSeq == 5L }

        viewModel.dispatch(AssistantUiIntent.DetachStream)
        val detached = viewModel.awaitState { !it.isSending }
        assertEquals(0, cancelCalls)
        assertEquals("run-detach-1", detached.activeRunId)
        assertEquals(5L, detached.lastEventSeq)

        viewModel.dispatch(AssistantUiIntent.Initialize(refreshToken = 0L))
        val (reconnectedRunId, afterSeq) = withTimeout(5_000) { reconnectArgs.await() }
        assertEquals("run-detach-1", reconnectedRunId)
        assertEquals(5L, afterSeq)

        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        val lastAssistant = completed.messages.last { it.role == AssistantRole.Assistant }
        assertEquals("完整无缺的最终正文内容", lastAssistant.content)
        assertEquals(null, completed.activeRunId)
        assertEquals(0L, completed.lastEventSeq)
    }

    @Test
    fun `cold start into RUNNING conversation resumes run stream and replaces bubble with final`() = runBlocking {
        val reconnectArgs = CompletableDeferred<Pair<String, Long>>()
        val repository = FakeAssistantRepository(
            listConversationsHandler = {
                Result.success(
                    AssistantConversationPage(
                        items = listOf(
                            AssistantConversationSummary(
                                id = "conv-running",
                                title = "进行中会话",
                                state = "RUNNING",
                                activeRunId = "run-running-9"
                            )
                        )
                    )
                )
            },
            loadConversationHistoryHandler = { _, _ ->
                Result.success(
                    listOf(
                        AssistantHistoryItem(role = "user", content = "帮我制定复习计划")
                    )
                )
            },
            getConversationHandler = {
                Result.success(
                    AssistantConversationSummary(
                        id = "conv-running",
                        title = "进行中会话",
                        state = "RUNNING",
                        activeRunId = "run-running-9"
                    )
                )
            },
            streamRunHandler = { runId, afterSeq, onEvent ->
                reconnectArgs.complete(runId to afterSeq)
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        runId = runId,
                        seq = 3L,
                        field = "reply",
                        delta = "草稿"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = runId,
                        seq = 4L,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "result": {
                                "reply": "最终完整复习计划"
                              }
                            }
                            """.trimIndent()
                        )
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        runId = runId,
                        seq = 5L,
                        done = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.Initialize(refreshToken = 1L))
        val (runId, afterSeq) = withTimeout(5_000) { reconnectArgs.await() }
        assertEquals("run-running-9", runId)
        assertEquals(0L, afterSeq)

        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        val lastAssistant = completed.messages.last { it.role == AssistantRole.Assistant }
        assertEquals("最终完整复习计划", lastAssistant.content)
    }

    @Test
    fun `final payload overwrites reply deltas and is not reverted on done`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        runId = "run-final-1",
                        seq = 1L,
                        field = "reply",
                        delta = "增量草稿"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = "run-final-1",
                        seq = 2L,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "event": "final",
                              "message": "ok",
                              "result": {
                                "reply": "后端落库完整正文"
                              }
                            }
                            """.trimIndent()
                        )
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        runId = "run-final-1",
                        seq = 3L,
                        done = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("测试 final 覆盖"))
        viewModel.dispatch(AssistantUiIntent.Send)
        val state = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }

        val lastAssistant = state.messages.last { it.role == AssistantRole.Assistant }
        assertEquals("后端落库完整正文", lastAssistant.content)
    }

    @Test
    fun `resolveApproval keeps final reply after done and reuses bubble on detach reconnect`() = runBlocking {
        val approvalStarted = CompletableDeferred<Unit>()
        val reconnectArgs = CompletableDeferred<Pair<String, Long>>()
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "input_required",
                        runId = "run-approve-1",
                        seq = 1L,
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "kind": "APPROVAL",
                              "prompt": "确认创建学习计划？",
                              "preview": {"title": "冲刺计划"},
                              "sequenceNo": 1
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            },
            streamApprovalHandler = { _, runId, _, _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        runId = runId,
                        seq = 2L,
                        field = "reply",
                        delta = "审批流增量草稿"
                    )
                )
                approvalStarted.complete(Unit)
                awaitCancellation()
            },
            streamRunHandler = { runId, afterSeq, onEvent ->
                reconnectArgs.complete(runId to afterSeq)
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = runId,
                        seq = 3L,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "result": {
                                "reply": "审批完成后的完整总结正文"
                              }
                            }
                            """.trimIndent()
                        )
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        runId = runId,
                        seq = 4L,
                        done = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("帮我创建冲刺计划"))
        viewModel.dispatch(AssistantUiIntent.Send)
        val waiting = viewModel.awaitState { it.approvalPrompt?.runId == "run-approve-1" && !it.isSending }
        val assistantCountBeforeApproval = waiting.messages.count { it.role == AssistantRole.Assistant }

        viewModel.dispatch(AssistantUiIntent.ResolveApproval(approved = true))
        approvalStarted.await()
        viewModel.awaitState { it.activeRunId == "run-approve-1" && it.lastEventSeq == 2L }

        viewModel.dispatch(AssistantUiIntent.DetachStream)
        viewModel.awaitState { !it.isSending }

        viewModel.dispatch(AssistantUiIntent.ResumeActiveRun)
        val (reconnectedRunId, afterSeq) = withTimeout(5_000) { reconnectArgs.await() }
        assertEquals("run-approve-1", reconnectedRunId)
        assertEquals(2L, afterSeq)

        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        assertEquals(assistantCountBeforeApproval, completed.messages.count { it.role == AssistantRole.Assistant })
        assertEquals("审批完成后的完整总结正文", completed.messages.last { it.role == AssistantRole.Assistant }.content)
    }

    @Test
    fun `resolveApproval does not revert final reply to delta on done`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "input_required",
                        runId = "run-approve-2",
                        seq = 1L,
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "kind": "APPROVAL",
                              "prompt": "确认删除旧计划？",
                              "preview": {"title": "旧计划"},
                              "sequenceNo": 1
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            },
            streamApprovalHandler = { _, runId, _, _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "delta",
                        runId = runId,
                        seq = 2L,
                        field = "reply",
                        delta = "原始增量文本"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = runId,
                        seq = 3L,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "result": {
                                "reply": "审批最终落库正文"
                              }
                            }
                            """.trimIndent()
                        )
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "done",
                        runId = runId,
                        seq = 4L,
                        done = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("删除旧计划"))
        viewModel.dispatch(AssistantUiIntent.Send)
        viewModel.awaitState { it.approvalPrompt?.runId == "run-approve-2" && !it.isSending }

        viewModel.dispatch(AssistantUiIntent.ResolveApproval(approved = true))
        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        assertEquals("审批最终落库正文", completed.messages.last { it.role == AssistantRole.Assistant }.content)
    }

    @Test
    fun `resolveApproval treats SSE error as Failed instead of Completed`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "input_required",
                        runId = "run-approve-err",
                        seq = 1L,
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "kind": "APPROVAL",
                              "toolName": "plan_generate",
                              "prompt": "确认生成计划？",
                              "sequenceNo": 1
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            },
            streamApprovalHandler = { _, runId, _, _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "error",
                        runId = runId,
                        seq = 2L,
                        error = "5020",
                        message = "上游模型服务超时",
                        done = true,
                        isError = true
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("生成冲刺计划"))
        viewModel.dispatch(AssistantUiIntent.Send)
        viewModel.awaitState { it.approvalPrompt?.runId == "run-approve-err" && !it.isSending }

        viewModel.dispatch(AssistantUiIntent.ResolveApproval(approved = true))
        val failed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Failed
        }
        assertEquals(StreamSessionState.Error, failed.streamState)
        assertFalse(failed.isResyncing)
        assertTrue(failed.statusMessage.orEmpty().contains("上游模型服务超时"))
        assertFalse(failed.statusMessage.orEmpty().contains("已确认并继续执行"))
    }

    @Test
    fun `resolveApproval treats SSE cancelled as Cancelled and clears resyncing`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "input_required",
                        runId = "run-approve-cancel",
                        seq = 1L,
                        done = true,
                        payload = json.parseToJsonElement(
                            """
                            {
                              "kind": "APPROVAL",
                              "toolName": "plan_delete_preview",
                              "prompt": "确认删除？",
                              "sequenceNo": 1
                            }
                            """.trimIndent()
                        )
                    )
                )
                Result.success(Unit)
            },
            streamApprovalHandler = { _, runId, _, _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "stage",
                        runId = runId,
                        seq = 2L,
                        stage = "resyncing"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "cancelled",
                        runId = runId,
                        seq = 3L,
                        done = true,
                        isCancelled = true,
                        message = "操作已取消"
                    )
                )
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)

        viewModel.dispatch(AssistantUiIntent.UpdateInput("删掉旧计划"))
        viewModel.dispatch(AssistantUiIntent.Send)
        viewModel.awaitState { it.approvalPrompt?.runId == "run-approve-cancel" && !it.isSending }

        viewModel.dispatch(AssistantUiIntent.ResolveApproval(approved = true))
        val cancelled = viewModel.awaitState {
            !it.isSending && it.streamState == StreamSessionState.Cancelled
        }
        assertEquals(AssistantFlowState.Idle, cancelled.flowState)
        assertFalse(cancelled.isResyncing)
        assertEquals(null, cancelled.approvalPrompt)
    }

    @Test
    fun `resolveApproval on restored WAITING_APPROVAL appends new bubble without overwriting prior turn`() = runBlocking {
        val pendingSummary = AssistantConversationSummary(
            id = "conv-restored",
            title = "恢复审批",
            state = "WAITING_APPROVAL",
            activeRunId = "run-restored-1",
            pendingApproval = AssistantPendingApproval(
                runId = "run-restored-1",
                sequenceNo = 1,
                toolName = "plan_generate",
                prompt = "确认写入三日复习计划？",
                preview = """{"title":"三日复习"}"""
            )
        )
        val repository = FakeAssistantRepository(
            listConversationsHandler = {
                Result.success(AssistantConversationPage(items = listOf(pendingSummary)))
            },
            getConversationHandler = { Result.success(pendingSummary) },
            loadConversationHistoryHandler = { _, _ ->
                Result.success(
                    listOf(
                        AssistantHistoryItem(role = "user", content = "先讲一下极限定义"),
                        AssistantHistoryItem(role = "assistant", content = "上一轮已完成的历史回复"),
                        AssistantHistoryItem(role = "user", content = "帮我生成三日复习计划")
                    )
                )
            },
            streamApprovalHandler = { _, runId, _, _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = runId,
                        seq = 10L,
                        payload = json.parseToJsonElement(
                            """{"result":{"reply":"已为你生成并保存三日复习计划。"}}"""
                        )
                    )
                )
                onEvent(SseStreamEvent(event = "done", runId = runId, seq = 11L, done = true))
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)
        val refreshEffect = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) {
                viewModel.effects.first { it == AssistantUiEffect.RefreshAfterToolMutation }
            }
        }

        viewModel.dispatch(AssistantUiIntent.Initialize(refreshToken = 0L))
        viewModel.awaitState { it.approvalPrompt?.runId == "run-restored-1" }

        viewModel.dispatch(AssistantUiIntent.ResolveApproval(approved = true))
        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        assertEquals(AssistantUiEffect.RefreshAfterToolMutation, refreshEffect.await())

        val assistantMessages = completed.messages.filter { it.role == AssistantRole.Assistant }
        assertEquals(2, assistantMessages.size)
        assertEquals("上一轮已完成的历史回复", assistantMessages[0].content)
        assertEquals("已为你生成并保存三日复习计划。", assistantMessages[1].content)
    }

    @Test
    fun `tool_result mutating tool triggers RefreshAfterToolMutation even when final omits agentsTrace`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "tool_result",
                        runId = "run-tool-direct",
                        seq = 1L,
                        field = "target_date_update",
                        payload = json.parseToJsonElement(
                            """{"field":"target_date_update","result":{"targetDate":"2026-12-25"}}"""
                        )
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = "run-tool-direct",
                        seq = 2L,
                        payload = json.parseToJsonElement(
                            """{"result":{"reply":"已将目标考试日更新为 2026-12-25。"}}"""
                        )
                    )
                )
                onEvent(SseStreamEvent(event = "done", runId = "run-tool-direct", seq = 3L, done = true))
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)
        val refreshEffect = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeout(5_000) {
                viewModel.effects.first { it == AssistantUiEffect.RefreshAfterToolMutation }
            }
        }

        viewModel.dispatch(AssistantUiIntent.UpdateInput("把考试日改成 2026-12-25"))
        viewModel.dispatch(AssistantUiIntent.Send)

        assertEquals(AssistantUiEffect.RefreshAfterToolMutation, refreshEffect.await())
        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        assertTrue(
            completed.messages.last { it.role == AssistantRole.Assistant }
                .agentsTrace
                .any { it.agentName == "target_date_update" && it.status == "SUCCESS" }
        )
    }

    @Test
    fun `isResyncing resets to false after stream completion so next run does not flash banner`() = runBlocking {
        val repository = FakeAssistantRepository(
            streamReplyHandler = { _, onEvent ->
                onEvent(
                    SseStreamEvent(
                        event = "stage",
                        runId = "run-resync-1",
                        seq = 0L,
                        stage = "resyncing"
                    )
                )
                onEvent(
                    SseStreamEvent(
                        event = "final",
                        runId = "run-resync-1",
                        seq = 5L,
                        payload = json.parseToJsonElement("""{"result":{"reply":"同步完成"}}""")
                    )
                )
                onEvent(SseStreamEvent(event = "done", runId = "run-resync-1", seq = 6L, done = true))
                Result.success(Unit)
            }
        )
        val viewModel = AssistantViewModel(userId = 1001L, repository = repository)
        viewModel.dispatch(AssistantUiIntent.UpdateInput("测试重同步"))
        viewModel.dispatch(AssistantUiIntent.Send)

        val completed = viewModel.awaitState {
            !it.isSending && it.flowState == AssistantFlowState.Completed
        }
        assertFalse(completed.isResyncing)
        assertFalse(completed.showResyncBanner)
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
    private val streamRunHandler: suspend (
        String,
        Long,
        suspend (SseStreamEvent) -> Unit
    ) -> Result<Unit> = { _, _, _ -> Result.success(Unit) },
    private val cancelRunHandler: suspend (String) -> Result<Unit> = { Result.success(Unit) },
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

    override suspend fun streamRun(
        runId: String,
        afterSeq: Long,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = streamRunHandler(runId, afterSeq, onEvent)

    override suspend fun cancelRun(runId: String): Result<Unit> = cancelRunHandler(runId)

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
