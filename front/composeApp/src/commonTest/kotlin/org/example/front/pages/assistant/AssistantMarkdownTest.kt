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

    @Test
    fun approvalPreviewJsonIsParsedIntoStructuredPlanSummaryWithoutRawBraces() {
        val rawPreview = """
            {
              "dateRange": "2026-11-26/2026-11-26",
              "draft": {
                "startDate": "2026-11-26",
                "endDate": "2026-11-26",
                "knowledgeTags": ["实数分类", "有理数", "无理数"],
                "tasks": [
                  {"date": "2026-11-26", "title": "实数分类错题精练 20 分钟", "planType": "REVIEW"},
                  {"date": "2026-11-26", "title": "有理数与无理数辨析 5 题", "planType": "PHOTO"}
                ]
              }
            }
        """.trimIndent()

        val parsed = parseApprovalPreview(rawPreview)
        assertEquals("2026-11-26", parsed.dateRangeLabel)
        assertEquals(listOf("实数分类", "有理数", "无理数"), parsed.knowledgeTags)
        assertEquals(2, parsed.tasks.size)
        assertTrue(parsed.tasks[0].title.contains("实数分类"))
        assertEquals("复习", parsed.tasks[0].typeLabel)
        assertEquals("拍题", parsed.tasks[1].typeLabel)
    }

    @Test
    fun markdownTableIsParsedCleanlyWhilePlainPipeParagraphStaysParagraph() {
        val raw = """
            今日安排如下：

            | 时间 | 内容 |
            |---|---|
            | 19:00–19:20 | **错题回顾**：`实数分类` |
            | 19:20–20:00 | 专题练习与订正 |

            普通文本里的 A | B 不带分隔线。
        """.trimIndent()

        val blocks = parseAssistantMarkdownBlocks(raw)
        assertEquals(3, blocks.size)
        assertIs<MarkdownBlock.Paragraph>(blocks[0])
        val table = assertIs<MarkdownBlock.Table>(blocks[1])
        assertEquals(listOf("时间", "内容"), table.headers)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("19:00–19:20", "**错题回顾**：`实数分类`"), table.rows[0])
        assertEquals(listOf("19:20–20:00", "专题练习与订正"), table.rows[1])
        assertIs<MarkdownBlock.Paragraph>(blocks[2])
    }

    @Test
    fun approvalPreviewParsesOptionalTaskTimeSlot() {
        val rawPreview = """
            {
              "draft": {
                "startDate": "2026-11-28",
                "endDate": "2026-11-28",
                "tasks": [
                  {"date": "2026-11-28", "title": "导数错题梳理", "startTime": "19:00", "endTime": "19:30"}
                ]
              }
            }
        """.trimIndent()

        val parsed = parseApprovalPreview(rawPreview)
        assertEquals(1, parsed.tasks.size)
        assertEquals("19:00–19:30", parsed.tasks[0].timeRangeLabel)
    }
}
