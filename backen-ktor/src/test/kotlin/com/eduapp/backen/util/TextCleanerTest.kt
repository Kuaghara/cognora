package com.eduapp.backen.util

import kotlin.test.Test
import kotlin.test.assertEquals

class TextCleanerTest {

    // ---- normalize ----

    @Test
    fun `normalize to lowercase`() {
        assertEquals("hello", TextCleaner.normalize("HELLO"))
        assertEquals("abc", TextCleaner.normalize("AbC"))
    }

    @Test
    fun `normalize removes Chinese punctuation`() {
        assertEquals("hello世界", TextCleaner.normalize("hello，世界。"))
        assertEquals("你好世界", TextCleaner.normalize("你好！世界？"))
        assertEquals("测试", TextCleaner.normalize("测试；：、（）【】《》"))
    }

    @Test
    fun `normalize removes English punctuation`() {
        assertEquals("helloworld", TextCleaner.normalize("hello, world!"))
        assertEquals("test", TextCleaner.normalize("t.e;s-t"))
    }

    @Test
    fun `normalize removes whitespace`() {
        assertEquals("helloworld", TextCleaner.normalize("hello world"))
        assertEquals("helloworld", TextCleaner.normalize("hello   world"))
        assertEquals("helloworld", TextCleaner.normalize(" hello\tworld\n"))
    }

    @Test
    fun `normalize empty string`() {
        assertEquals("", TextCleaner.normalize(""))
        assertEquals("", TextCleaner.normalize("   "))
    }

    @Test
    fun `normalize mixed scenario`() {
        assertEquals("helloworld123", TextCleaner.normalize("Hello，World！123"))
    }

    // ---- tokenize ----

    @Test
    fun `tokenize English splits by space`() {
        assertEquals(listOf("hello", "world"), TextCleaner.tokenize("hello world"))
        assertEquals(listOf("a", "b", "c"), TextCleaner.tokenize("a b c"))
    }

    @Test
    fun `tokenize Chinese splits by character`() {
        assertEquals(listOf("你", "好", "世", "界"), TextCleaner.tokenize("你好世界"))
        assertEquals(listOf("测", "试"), TextCleaner.tokenize("测试"))
    }

    @Test
    fun `tokenize mixed Chinese with spaces splits by space`() {
        assertEquals(listOf("你", "好"), TextCleaner.tokenize("你 好"))
    }

    @Test
    fun `tokenize empty string`() {
        assertEquals(emptyList(), TextCleaner.tokenize(""))
    }

    @Test
    fun `tokenize trims whitespace`() {
        assertEquals(listOf("hello", "world"), TextCleaner.tokenize("  hello   world  "))
    }
}
