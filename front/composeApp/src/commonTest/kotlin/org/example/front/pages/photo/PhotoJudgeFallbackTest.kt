package org.example.front.pages.photo

import kotlinx.coroutines.runBlocking
import org.example.front.model.PhotoAnalyzeResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PhotoJudgeFallbackTest {

    @Test
    fun `rule fallback solves supported arithmetic expression`() {
        val result = assertNotNull(solveSimpleArithmetic("求 12 × 3 = ?", ""))

        assertEquals("36", result.standardAnswer)
        assertEquals("SOLVE", result.mode)
        assertEquals("RULE", result.resultSource)
    }

    @Test
    fun `rule fallback judges numeric answer`() {
        val result = assertNotNull(solveSimpleArithmetic("8 / 2", "4"))

        assertEquals(true, result.isCorrect)
        assertEquals(100, result.score)
        assertEquals("JUDGE", result.mode)
    }

    @Test
    fun `unsupported question does not fabricate result`() {
        assertNull(solveSimpleArithmetic("证明勾股定理", ""))
    }

    @Test
    fun `disabled edge model still reports rule degradation`() = runBlocking {
        val fallback = DefaultPhotoJudgeFallback()

        val outcome = fallback.solve("1+1", "", allowEdgeModel = false)
        assertTrue(outcome is PhotoJudgeFallbackOutcome.Completed)
        val completed = outcome as PhotoJudgeFallbackOutcome.Completed

        assertEquals(PhotoFallbackSource.RULE, completed.source)
        assertTrue(completed.message.contains("端侧模型回退已关闭"))
    }

    @Test
    fun `unavailable edge model and unsupported rule are explicit`() = runBlocking {
        val fallback = DefaultPhotoJudgeFallback(
            edgeModel = UnavailablePhotoEdgeModelSolver("模型包缺失")
        )

        val outcome = fallback.solve("证明勾股定理", "", allowEdgeModel = true)
        assertTrue(outcome is PhotoJudgeFallbackOutcome.Unavailable)
        val unavailable = outcome as PhotoJudgeFallbackOutcome.Unavailable

        assertTrue(unavailable.reason.contains("模型包缺失"))
        assertTrue(unavailable.reason.contains("本地规则不支持"))
    }

    @Test
    fun `edge model result is labelled as edge degradation`() = runBlocking {
        val fallback = DefaultPhotoJudgeFallback(
            edgeModel = object : PhotoEdgeModelSolver {
                override suspend fun solve(
                    questionText: String,
                    answerText: String
                ): PhotoEdgeModelOutcome {
                    return PhotoEdgeModelOutcome.Success(
                        PhotoAnalyzeResult(
                            errorType = "",
                            explanation = "端侧模型结果",
                            knowledgeTags = emptyList(),
                            resultSource = "EDGE_MODEL"
                        )
                    )
                }
            }
        )

        val outcome = fallback.solve("证明勾股定理", "", allowEdgeModel = true)
        assertTrue(outcome is PhotoJudgeFallbackOutcome.Completed)
        val completed = outcome as PhotoJudgeFallbackOutcome.Completed

        assertEquals(PhotoFallbackSource.EDGE_MODEL, completed.source)
        assertTrue(completed.message.contains("端侧模型"))
    }
}