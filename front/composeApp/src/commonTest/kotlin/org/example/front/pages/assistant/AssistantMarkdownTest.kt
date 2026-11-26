package org.example.front.pages.assistant

import kotlinx.datetime.TimeZone
import org.example.front.ui.theme.UiTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class AssistantMarkdownTest {
    @Test
    fun gluedChineseMarkdownBulletsAreRepairedIntoSeparateBlocks() {
        val legacyReply =
            "- **查看学习情况**：近7天学习报告、错题本、本周计划进展- **制定计划**：围绕「数学冲刺」生成学习计划草案"
        val blocks = parseAssistantMarkdownBlocks(legacyReply)

        assertEquals(2, blocks.size)
        val first = assertIs<MarkdownBlock.BulletItem>(blocks[0])
        val second = assertIs<MarkdownBlock.BulletItem>(blocks[1])
        assertTrue(first.text.contains("查看学习情况"))
        assertTrue(second.text.contains("制定计划"))
    }

    @Test
    fun inlineMarkdownParsesBoldAndCodeWithoutRawAsterisks() {
        val rendered = parseInlineMarkdown(
            text = "请先看 **二次函数** 的 `y = ax^2` 图像",
            strongColor = UiTokens.Colors.text,
            codeColor = UiTokens.Colors.primaryStrong,
            codeBackground = UiTokens.Colors.primarySoft,
        )

        assertEquals("请先看 二次函数 的  y = ax^2  图像", rendered.text)
        assertTrue(rendered.spanStyles.size >= 2)
    }

    @Test
    fun conversationStatesAndTimestampsAreLocalizedCleanly() {
        assertEquals("可继续", conversationStateDisplay("IDLE").label)
        assertEquals("思考中", conversationStateDisplay("RUNNING").label)
        assertEquals("待确认", conversationStateDisplay("WAITING_APPROVAL").label)
        assertEquals("待补充", conversationStateDisplay("WAITING_INPUT").label)
        assertEquals("已完成", conversationStateDisplay("COMPLETED").label)
        assertEquals(
            "11-27 00:21",
            formatConversationTimestamp(
                raw = "2026-11-26T16:21:05Z",
                timeZone = TimeZone.of("Asia/Shanghai"),
            )
        )
        assertEquals("刚刚更新", formatConversationTimestamp(null))
    }
}
