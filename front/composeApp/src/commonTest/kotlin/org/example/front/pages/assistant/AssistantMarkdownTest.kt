package org.example.front.pages.assistant

import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import kotlinx.datetime.TimeZone
import org.example.front.ui.theme.UiTokens
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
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

    @Test
    fun htmlLineBreaksAreConvertedInProseBulletsAndTableCells() {
        val raw = """
            第一行<br>第二行 <br/> 第三行<BR />第四行

            - 重点一<br>补充说明

            | 阶段 | 任务安排 |
            |---|---|
            | 上午 | 数学错题<br>英语阅读 <br /> 复盘总结 |
            | 晚上 | 政治背诵<br/>整理笔记 |
        """.trimIndent()

        val blocks = parseAssistantMarkdownBlocks(raw)
        assertEquals(3, blocks.size)

        val paragraph = assertIs<MarkdownBlock.Paragraph>(blocks[0])
        assertEquals("第一行\n第二行\n第三行\n第四行", paragraph.text)

        val bullet = assertIs<MarkdownBlock.BulletItem>(blocks[1])
        assertEquals("重点一\n补充说明", bullet.text)

        val table = assertIs<MarkdownBlock.Table>(blocks[2])
        assertEquals(2, table.rows.size)
        assertEquals("数学错题\n英语阅读\n复盘总结", table.rows[0][1])
        assertEquals("政治背诵\n整理笔记", table.rows[1][1])
        assertFalse(table.rows[0][1].contains("<br", ignoreCase = true))
    }

    @Test
    fun horizontalRulesAndH4HeadingsAreParsedCleanly() {
        val raw = """
            # 一级标题
            ## 二级标题
            ### 三级标题
            #### 四级细化标题
            ---
            段落一
            ***
            * * *
            ___
            段落二
        """.trimIndent()

        val blocks = parseAssistantMarkdownBlocks(raw)
        assertEquals(10, blocks.size)
        assertEquals(MarkdownBlock.Heading(1, "一级标题"), blocks[0])
        assertEquals(MarkdownBlock.Heading(2, "二级标题"), blocks[1])
        assertEquals(MarkdownBlock.Heading(3, "三级标题"), blocks[2])
        assertEquals(MarkdownBlock.Heading(4, "四级细化标题"), blocks[3])
        assertIs<MarkdownBlock.Divider>(blocks[4])
        assertEquals(MarkdownBlock.Paragraph("段落一"), blocks[5])
        assertIs<MarkdownBlock.Divider>(blocks[6])
        assertIs<MarkdownBlock.Divider>(blocks[7])
        assertIs<MarkdownBlock.Divider>(blocks[8])
        assertEquals(MarkdownBlock.Paragraph("段落二"), blocks[9])
    }

    @Test
    fun fencedCodeBlocksPreserveIndentationAndLiteralHtmlTags() {
        val raw = """
            示例实现：

            ```kotlin
            fun add(a: Int, b: Int): Int {
                // keep literal <br> inside code
                return a + b
            }
            ```

            ```
            plain block
            ```
        """.trimIndent()

        val blocks = parseAssistantMarkdownBlocks(raw)
        assertEquals(3, blocks.size)
        assertIs<MarkdownBlock.Paragraph>(blocks[0])

        val kotlinBlock = assertIs<MarkdownBlock.CodeBlock>(blocks[1])
        assertEquals("kotlin", kotlinBlock.language)
        assertEquals(
            "fun add(a: Int, b: Int): Int {\n    // keep literal <br> inside code\n    return a + b\n}",
            kotlinBlock.code,
        )

        val plainBlock = assertIs<MarkdownBlock.CodeBlock>(blocks[2])
        assertNull(plainBlock.language)
        assertEquals("plain block", plainBlock.code)
    }

    @Test
    fun unclosedStreamingCodeFenceRendersAsCodeBlockWithoutRawBackticks() {
        val partial = "```python\nx = 1\ny = 2"
        val blocks = parseAssistantMarkdownBlocks(partial)

        assertEquals(1, blocks.size)
        val codeBlock = assertIs<MarkdownBlock.CodeBlock>(blocks[0])
        assertEquals("python", codeBlock.language)
        assertEquals("x = 1\ny = 2", codeBlock.code)
    }

    @Test
    fun inlineItalicWorksAlongsideBoldWithoutBreakingMathExpressions() {
        val rendered = parseInlineMarkdown(
            text = "请区分 **二次函数** 与 *一次函数*，注意 2 * 3 = 6、2*3*4 与 a*b*c",
            strongColor = UiTokens.Colors.text,
            codeColor = UiTokens.Colors.primaryStrong,
            codeBackground = UiTokens.Colors.primarySoft,
        )

        assertEquals(
            "请区分 二次函数 与 一次函数，注意 2 * 3 = 6、2*3*4 与 a*b*c",
            rendered.text,
        )
        assertTrue(
            rendered.spanStyles.any {
                it.item.fontWeight == FontWeight.SemiBold &&
                    rendered.text.substring(it.start, it.end) == "二次函数"
            }
        )
        assertTrue(
            rendered.spanStyles.any {
                it.item.fontStyle == FontStyle.Italic &&
                    rendered.text.substring(it.start, it.end) == "一次函数"
            }
        )
        assertEquals(2, rendered.spanStyles.size)
    }

    @Test
    fun unclosedAsteriskDoesNotSwallowFollowingBoldSpan() {
        val rendered = parseInlineMarkdown(
            text = "*提示前缀 **核心结论** 结束",
            strongColor = UiTokens.Colors.text,
            codeColor = UiTokens.Colors.primaryStrong,
            codeBackground = UiTokens.Colors.primarySoft,
        )

        assertEquals("*提示前缀 核心结论 结束", rendered.text)
        assertEquals(1, rendered.spanStyles.size)
        assertEquals(FontWeight.SemiBold, rendered.spanStyles[0].item.fontWeight)
    }

    @Test
    fun composerQuickPromptsUseProvidedListAndFallbackWhenEmpty() {
        val custom = resolveComposerQuickPrompts(
            listOf(
                QuickPrompt(label = "解导数", content = "帮我梳理导数压轴题思路"),
                QuickPrompt(label = "  ", content = "ignored"),
            )
        )
        assertEquals(listOf("解导数" to "帮我梳理导数压轴题思路"), custom)

        val fallback = resolveComposerQuickPrompts(emptyList())
        assertEquals(5, fallback.size)
        assertEquals("看周报", fallback.first().first)
    }

    @Test
    fun assistantBubbleWidthScalesProportionallyOnWideScreensUpTo520Dp() {
        val phoneWidth = computeAssistantBubbleMaxWidthDp(containerWidthDp = 328f, isAssistant = true)
        val mumuWidth = computeAssistantBubbleMaxWidthDp(containerWidthDp = 608f, isAssistant = true)
        val tabletWidth = computeAssistantBubbleMaxWidthDp(containerWidthDp = 900f, isAssistant = true)

        assertTrue(phoneWidth in 240f..286f)
        assertTrue(mumuWidth > 480f && mumuWidth <= 520f)
        assertEquals(520f, tabletWidth)
    }

    @Test
    fun resyncBannerShowsOnlyWhileSendingAndResyncing() {
        val base = AssistantPageUiState(
            messages = emptyList(),
            inputText = "",
            isSending = true,
            isResyncing = true,
            statusMessage = "正在同步最新生成结果…",
        )
        assertTrue(base.showResyncBanner)
        assertFalse(base.copy(isResyncing = false).showResyncBanner)
        assertFalse(base.copy(isSending = false).showResyncBanner)
    }
}
