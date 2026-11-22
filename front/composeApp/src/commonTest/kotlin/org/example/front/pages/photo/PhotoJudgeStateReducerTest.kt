package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.pages.common.stream.StreamSessionState

class PhotoJudgeStateReducerTest {

    @Test
    fun `confirming recognized text starts analysis with edited text preserved`() {
        val current = PhotoJudgeUiState(
            step = PhotoJudgeStep.ConfirmAnswer,
            questionText = "用户确认后的题目",
            answerText = "用户确认后的答案"
        )

        val reduction = reducePhotoJudgeIntent(
            current = current,
            intent = PhotoJudgeIntent.ConfirmRecognizedText
        )

        assertEquals(PhotoJudgeCommand.Analyze, reduction.command)
        assertEquals(PhotoJudgeStep.Result, reduction.state.step)
        assertEquals("用户确认后的题目", reduction.state.questionText)
        assertEquals("用户确认后的答案", reduction.state.answerText)
        assertTrue(reduction.state.isBusy)
        assertTrue(reduction.state.isStreaming)
    }

    @Test
    fun `cancel reducer converges active analysis state`() {
        val current = PhotoJudgeUiState(
            step = PhotoJudgeStep.Result,
            isBusy = true,
            isStreaming = true,
            streamState = StreamSessionState.Streaming,
            streamProgress = "AI正在思考中"
        )

        val reduction = reducePhotoJudgeIntent(
            current = current,
            intent = PhotoJudgeIntent.Cancel
        )

        assertEquals(PhotoJudgeCommand.Cancel, reduction.command)
        assertFalse(reduction.state.isBusy)
        assertFalse(reduction.state.isStreaming)
        assertEquals(StreamSessionState.Cancelled, reduction.state.streamState)
        assertEquals("已取消本次分析", reduction.state.statusMessage)
        assertNull(reduction.state.streamProgress)
    }

    @Test
    fun `should clear stream delta when final photo result arrives`() {
        val current = PhotoJudgeUiState(
            step = PhotoJudgeStep.Result,
            isBusy = true,
            isStreaming = true,
            streamState = StreamSessionState.Finalizing,
            streamProgress = "正在整理最终结果...",
            streamDelta = "先根据你的作答判断关键错误，再给出讲解。",
            statusMessage = "AI 判题中..."
        )
        val result = PhotoAnalyzeResult(
            isCorrect = false,
            score = 62,
            errorType = "CALCULATION",
            explanation = "你前面的列式是对的，问题出在最后一步计算结果。",
            standardAnswer = "x=3",
            analysis = "你前面的列式是对的，问题出在最后一步计算结果。",
            knowledgeTags = listOf("一元一次方程")
        )

        val next = reducePhotoAnalyzeCompleted(current, result)

        assertEquals(result, next.result)
        assertEquals("", next.streamDelta)
        assertFalse(next.isBusy)
        assertFalse(next.isStreaming)
        assertEquals(StreamSessionState.Done, next.streamState)
        assertEquals("判题完成", next.statusMessage)
        assertNull(next.errorMessage)
    }
}
