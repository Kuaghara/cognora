package com.eduapp.backen.service

import kotlin.test.Test
import kotlin.test.assertTrue

class ReciteComparisonEngineTest {
    private val engine = ReciteComparisonEngine()

    @Test
    fun `should return high accuracy when text matches`() {
        val result = engine.compare("春眠不觉晓", "春眠不觉晓")
        assertTrue(result.accuracy >= 99.0)
        assertTrue(result.missingWords.isEmpty())
        assertTrue(result.wrongWords.isEmpty())
    }

    @Test
    fun `should identify missing words`() {
        val result = engine.compare("床前明月光疑是地上霜", "床前月光")
        assertTrue(result.missingWords.isNotEmpty())
        assertTrue(result.accuracy < 90.0)
    }
}
