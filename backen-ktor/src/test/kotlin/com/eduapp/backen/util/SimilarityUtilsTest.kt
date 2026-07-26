package com.eduapp.backen.util

import kotlin.test.Test
import kotlin.test.assertEquals

class SimilarityUtilsTest {

    @Test
    fun `identical strings return 1 dot 0`() {
        assertEquals(1.0, SimilarityUtils.similarity("abc", "abc"))
        assertEquals(1.0, SimilarityUtils.similarity("", ""))
        assertEquals(1.0, SimilarityUtils.similarity("kitten", "kitten"))
    }

    @Test
    fun `completely different strings return 0 dot 0`() {
        assertEquals(0.0, SimilarityUtils.similarity("abc", "xyz"))
    }

    @Test
    fun `one empty string returns 0 dot 0`() {
        assertEquals(0.0, SimilarityUtils.similarity("abc", ""))
        assertEquals(0.0, SimilarityUtils.similarity("", "abc"))
    }

    @Test
    fun `both empty returns 1 dot 0`() {
        assertEquals(1.0, SimilarityUtils.similarity("", ""))
    }

    @Test
    fun `single character substitution`() {
        val result = SimilarityUtils.similarity("abc", "abd")
        assertEquals(2.0 / 3.0, result, 0.0001)
    }

    @Test
    fun `kitten to sitting classic Levenshtein case`() {
        val result = SimilarityUtils.similarity("kitten", "sitting")
        val expected = 1.0 - 3.0 / 7.0  // distance=3, maxLen=7
        assertEquals(expected, result, 0.0001)
    }
}
