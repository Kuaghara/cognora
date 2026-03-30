package org.example.front.pages.assistant

import org.example.front.pages.common.stream.StreamSessionState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AssistantLocalizationTest {

    @Test
    fun `status and agent names should be localized to readable chinese`() {
        assertEquals("协调员", agentNameLabel("coordinator"))
        assertEquals("已完成", agentStatusLabel("SUCCESS"))

        val localized = localizeAssistantMetaText("solver streaming started")
        assertTrue(localized.contains("解题员"))
        assertTrue(localized.contains("流式输出"))
    }

    @Test
    fun `should localize collaboration temporary terms from mixed english`() {
        assertEquals("阶段：协调员 路由", localizeAssistantMetaText("stage: coordinator_route"))
        assertEquals("工具已就绪", localizeAssistantMetaText("tools prepared"))
        assertEquals("学习教练 生成中 最终答案", localizeAssistantMetaText("coach is generating final answer"))
    }

    @Test
    fun `should infer actions from chinese outgoing message`() {
        val actions = inferAssistantActionsFromOutgoing("请帮我新增计划并设置目标日，同时看错题本")
        val types = actions.map { it.type }

        assertTrue(types.contains("OPEN_PLAN_ADD"))
        assertTrue(types.contains("OPEN_TARGET_DATE_EDITOR"))
        assertTrue(types.contains("OPEN_WRONGBOOK"))
    }

    @Test
    fun `stream session status message should be readable chinese`() {
        assertEquals("正在连接助教服务...", assistantStateMessage(StreamSessionState.Connecting))
        assertEquals("正在整理最终回复...", assistantStateMessage(StreamSessionState.Finalizing))
    }

    @Test
    fun `custom assistant name should override coach and assistant labels`() {
        assertEquals("英语教师", agentNameLabel("coach", customAssistantName = "英语教师"))
        assertEquals("英语教师", agentNameLabel("assistant", customAssistantName = "英语教师"))
        assertEquals("协调员", agentNameLabel("coordinator", customAssistantName = "英语教师"))
    }

    @Test
    fun `collaboration lines should apply custom name and localize english fields`() {
        val uiState = AssistantPageUiState(
            messages = emptyList(),
            inputText = "",
            isSending = false,
            agentDialogLines = listOf(
                AssistantAgentDialogLine(
                    agentKey = "assistant",
                    agentName = "assistant",
                    content = "name=英语教师, bio=一位高中的英语教师",
                    status = "APPLIED",
                    durationMs = 5700L
                ),
                AssistantAgentDialogLine(
                    agentKey = "coach",
                    agentName = "coach",
                    content = "学习教练 streamed",
                    status = "DONE",
                    durationMs = 1200L
                )
            ),
            statusMessage = null
        )

        val lines = buildCollaborationLines(uiState, assistantDisplayName = "英语教师")

        assertEquals(2, lines.size)
        assertEquals("英语教师", lines[0].speaker)
        assertTrue(lines[0].text.contains("名称=英语教师"))
        assertTrue(lines[0].text.contains("简介=一位高中的英语教师"))
        assertEquals("已应用", agentStatusLabel(lines[0].status))
        assertEquals("英语教师", lines[1].speaker)
        assertTrue(lines[1].text.contains("流式输出"))
    }

    @Test
    fun `stage fallback lines should also use custom assistant name`() {
        val uiState = AssistantPageUiState(
            messages = emptyList(),
            inputText = "",
            isSending = false,
            stageTimeline = listOf(
                AssistantStageTraceItem(
                    id = 1L,
                    title = "coach_stream",
                    detail = null,
                    elapsedMs = 900L
                )
            ),
            statusMessage = null
        )

        val lines = buildCollaborationLines(uiState, assistantDisplayName = "英语教师")

        assertEquals(1, lines.size)
        assertEquals("英语教师", lines.first().speaker)
    }
    @Test
    fun `assistant message sender label should use ai study group naming`() {
        assertEquals("AI助学团", messageSenderLabel(isAssistant = true))
        assertEquals("我", messageSenderLabel(isAssistant = false))
    }
}
