package org.example.front.pages.photo

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PhotoMathFormatTest {
    @Test
    fun `formats common latex fractions roots powers and operators`() {
        val raw = "计算 \$\\frac{1}{3} + \\sqrt{2} \\times x^2 \\leq \\pi\$"
        assertTrue(containsMathMarkup(raw))
        assertEquals("计算 1/3 + √2 × x² ≤ π", formatMathPreview(raw))
    }

    @Test
    fun `unwraps font style wrappers and greek variants`() {
        assertEquals("c", formatMathPreview("\$\$\\mathbf{c}\$\$"))
        assertEquals("π", formatMathPreview("\$\\varpi\$"))
        assertEquals("√2", formatMathPreview("\$\\sqrt{2 ~}\$"))
    }

    @Test
    fun `keeps plain chinese text untouched`() {
        val plain = "已知三角形面积为 12 平方厘米"
        assertFalse(containsMathMarkup(plain))
        assertEquals(plain, formatMathPreview(plain))
    }
}
