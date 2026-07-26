package com.eduapp.backen.service

import com.eduapp.backen.domain.model.ErrorType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoRuleEngineTest {
    private val engine = PhotoRuleEngine()

    @Test
    fun `should mark correct when normalized answers are equal`() {
        val result = engine.evaluate(
            questionText = "请计算分数加法",
            standardAnswer = "1/2 + 1/2 = 1",
            studentAnswer = "1/2+1/2=1"
        )

        assertTrue(result.isCorrect)
        assertEquals(100, result.score)
        assertEquals(ErrorType.CORRECT, result.errorType)
    }

    @Test
    fun `should mark calculation error when result differs`() {
        val result = engine.evaluate(
            questionText = "解方程：x+2=5",
            standardAnswer = "x=3",
            studentAnswer = "x=4"
        )

        assertFalse(result.isCorrect)
        assertEquals(ErrorType.CALCULATION, result.errorType)
        assertTrue(result.score in 0..99)
    }

    @Test
    fun `should derive standard answer for simple linear equation`() {
        val solved = engine.tryDeriveStandardAnswer("解方程：x+2=5")
        assertEquals("3", solved?.first)
    }

    @Test
    fun `should derive standard answer for coefficient linear equation`() {
        val solved = engine.tryDeriveStandardAnswer("解方程：2x+3=7")
        assertEquals("2", solved?.first)
    }

    @Test
    fun `should derive standard answer for division linear equation`() {
        val solved = engine.tryDeriveStandardAnswer("解方程：x/2=3")
        assertEquals("6", solved?.first)
    }

    @Test
    fun `should derive standard answer for arithmetic expression`() {
        val solved = engine.tryDeriveStandardAnswer("计算：(12-3)*2")
        assertEquals("18", solved?.first)
    }
}
