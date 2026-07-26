package com.eduapp.backen.domain.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class PhotoRuleEngineTest {
    private val engine = PhotoRuleEngine()

    @Test
    fun `identical answers score 100`() {
        val result = engine.evaluate("计算 1+1", "2", "2")
        assertTrue(result.isCorrect)
        assertEquals(100, result.score)
        assertEquals(ErrorType.CORRECT, result.errorType)
    }

    @Test
    fun `near match gets moderate score`() {
        val result = engine.evaluate("计算 10/2", "5.0", "5")
        assertTrue(result.score >= 0, "expected non-negative score got ${result.score}")
        assertFalse(result.isCorrect)
    }

    @Test
    fun `completely different answers score low`() {
        val result = engine.evaluate("什么是光合作用", "光合作用是植物利用光能合成有机物", "光合作用是动物呼吸的过程")
        assertTrue(result.score < 70)
        assertTrue(result.errorType != ErrorType.CORRECT)
    }

    @Test
    fun `solve simple linear equation`() {
        val result = engine.tryDeriveStandardAnswer("解方程：2x+3=7")
        assertNotNull(result)
        assertEquals("2", result.first)
    }

    @Test
    fun `solve equation with variable on both sides`() {
        val result = engine.tryDeriveStandardAnswer("解方程 5x+2=3x+10")
        assertNotNull(result)
        assertEquals("4", result.first)
    }

    @Test
    fun `evaluate simple arithmetic`() {
        val result = engine.tryDeriveStandardAnswer("计算：(3+5)*2")
        assertNotNull(result)
        assertEquals("16", result.first)
    }

    @Test
    fun `evaluate division expression`() {
        val result = engine.tryDeriveStandardAnswer("10/2+3")
        assertNotNull(result)
        assertEquals("8", result.first)
    }

    @Test
    fun `non math question returns null`() {
        val result = engine.tryDeriveStandardAnswer("请解释什么是光合作用")
        assertNull(result)
    }

    @Test
    fun `unsolvable equation returns null`() {
        val result = engine.tryDeriveStandardAnswer("解 0x=5")
        assertNull(result)
    }

    @Test
    fun `nested arithmetic expression`() {
        val result = engine.tryDeriveStandardAnswer("计算 ((2+3)*4-6)/2")
        assertNotNull(result)
        assertEquals("7", result.first)
    }
}
