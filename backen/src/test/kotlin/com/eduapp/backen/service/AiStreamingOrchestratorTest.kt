package com.eduapp.backen.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AiStreamingOrchestratorTest {

    @Test
    fun `should keep draft explanation details when merging final photo explanation`() {
        val draft = "你在第二步把 18 误算成了 16，所以最后结果偏小。"
        val streamed = "这道题要先按顺序计算，再认真检查最后一步。"

        val merged = mergePhotoFinalExplanation(draft, streamed)

        assertTrue(merged.contains("误算成了 16"))
        assertTrue(merged.contains("认真检查最后一步"))
    }

    @Test
    fun `should fall back to draft explanation when streamed explanation is blank`() {
        val draft = "你已经列对了式子，错误出在最后一步。"

        val merged = mergePhotoFinalExplanation(draft, "   ")

        assertEquals(draft, merged)
    }

    @Test
    fun `should include written answer and draft conclusion in photo prompt`() {
        val prompt = buildPhotoExplanationPrompt(
            questionText = "解方程 x+2=5",
            writtenAnswer = "x=4",
            standardAnswer = "x=3",
            draftExplanation = "你把移项后的计算做错了，正确结果应为 x=3。",
            score = 40,
            errorType = "CALCULATION",
            knowledgeTags = listOf("一元一次方程")
        )

        assertTrue(prompt.contains("学生已写答案：x=4"))
        assertTrue(prompt.contains("已有判题结论：你把移项后的计算做错了"))
        assertTrue(prompt.contains("必须围绕学生已写答案"))
    }
}
