package com.eduapp.backen.domain.service

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ReciteComparisonEngineTest {
    private val engine = ReciteComparisonEngine()

    @Test
    fun `exact match gives 100 accuracy`() {
        val result = engine.compare("静夜思 床前明月光", "静夜思 床前明月光")
        assertEquals(100.0, result.accuracy)
        assertTrue(result.missingWords.isEmpty())
        assertTrue(result.wrongWords.isEmpty())
    }

    @Test
    fun `half missing gives moderate accuracy`() {
        val result = engine.compare("春眠不觉晓处处闻啼鸟", "春眠不觉晓")
        assertTrue(result.accuracy in 40.0..60.0, "expected ~50% got ${result.accuracy}")
        assertTrue(result.missingWords.isNotEmpty())
    }

    @Test
    fun `empty standard returns zero accuracy`() {
        val result = engine.compare("", "some text")
        assertEquals(0.0, result.accuracy)
        assertEquals("标准文本为空，无法评分。", result.suggestion)
    }

    @Test
    fun `empty recitation counts all as missing`() {
        val result = engine.compare("床前明月光 疑是地上霜", "")
        assertEquals(0.0, result.accuracy)
        assertEquals(2, result.missingWords.size)
        assertTrue(result.wrongWords.isEmpty())
    }

    @Test
    fun `wrong word detected in recitation`() {
        val result = engine.compare("床前明月光", "窗前明月光")
        assertTrue(result.accuracy < 100.0)
    }

    @Test
    fun `duplicate words handled correctly`() {
        val result = engine.compare("山 山 水", "山 水 水")
        assertTrue(result.accuracy in 60.0..72.0, "expected ~66.6% got ${result.accuracy}")
    }

    @Test
    fun `high accuracy suggests filling missing words`() {
        val result = engine.compare(
            "春眠不觉晓 处处闻啼鸟 夜来风雨声 花落知多少",
            "春眠不觉晓 处处闻啼鸟 夜来风雨声"
        )
        assertTrue(result.accuracy >= 70.0)
        assertTrue(result.suggestion.contains("漏读") || result.suggestion.contains("补全"))
    }

    @Test
    fun `perfect match encourages continuation`() {
        val result = engine.compare("静夜思", "静夜思")
        assertEquals(100.0, result.accuracy)
        assertTrue(result.suggestion.contains("准确") || result.suggestion.contains("保持"))
    }
}
