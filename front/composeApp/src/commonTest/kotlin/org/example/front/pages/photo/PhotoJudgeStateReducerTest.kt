package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.pages.common.stream.StreamSessionState

class PhotoJudgeStateReducerTest {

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
