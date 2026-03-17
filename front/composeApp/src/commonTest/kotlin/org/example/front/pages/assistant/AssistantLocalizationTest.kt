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
}
