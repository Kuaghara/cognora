package org.example.front.network

import kotlinx.serialization.json.Json
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SseEventParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `parse meta progress frame`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "meta",
            rawData = """{"event":"meta","seq":1,"stage":"analyzing","progress":"正在分析"}"""
        )

        assertEquals("meta", event.event)
        assertEquals(1L, event.seq)
        assertEquals("analyzing", event.stage)
        assertEquals("正在分析", event.progress)
        assertFalse(event.done)
        assertFalse(event.isError)
    }

    @Test
    fun `parse delta text with field`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "delta",
            rawData = """{"seq":2,"field":"content","text":"你好"}"""
        )

        assertEquals("delta", event.event)
        assertEquals(2L, event.seq)
        assertEquals("content", event.field)
        assertEquals("你好", event.delta)
        assertFalse(event.done)
    }

    @Test
    fun `parse final and done frames`() {
        val finalEvent = SseEventParser.parse(
            json = json,
            eventName = "final",
            rawData = """{"event":"final","data":{"reply":"完成"}}"""
        )
        val doneEvent = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = "[DONE]"
        )

        assertTrue(finalEvent.done)
        assertNotNull(finalEvent.payload)
        assertTrue(doneEvent.done)
    }

    @Test
    fun `parse error frame`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "error",
            rawData = """{"event":"error","error":"服务异常","done":true}"""
        )

        assertTrue(event.isError)
        assertEquals("服务异常", event.error)
        assertTrue(event.done)
    }
}
