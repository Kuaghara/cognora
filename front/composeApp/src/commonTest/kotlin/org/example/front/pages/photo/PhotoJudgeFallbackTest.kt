package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class PhotoJudgeFallbackTest {

    @Test
    fun `rule fallback solves supported arithmetic expression`() {
        val result = assertNotNull(solveSimpleArithmetic("12 * 3", ""))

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
}
