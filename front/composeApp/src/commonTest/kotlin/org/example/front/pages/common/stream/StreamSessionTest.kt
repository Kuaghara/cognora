package org.example.front.pages.common.stream

import org.example.front.model.SseStreamEvent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class StreamSessionTest {

    @Test
    fun `delta text should accumulate with throttle`() {
        var now = 0L
        val session = StreamSession(
            throttleWindowMs = 50L,
            nowMs = { now }
        )

        val first = session.consume(
            SseStreamEvent(event = "delta", field = "content", delta = "你")
        )
        assertEquals(null, first)

        now = 70L
        val second = session.consume(
            SseStreamEvent(event = "delta", field = "content", delta = "好")
        )
        assertNotNull(second)
        assertEquals("你好", second.fieldsText["content"])
        assertEquals(StreamSessionState.Streaming, second.state)
    }

    @Test
    fun `done without final should keep delta and mark doneWithoutFinal`() {
        var now = 0L
        val session = StreamSession(
            throttleWindowMs = 50L,
            nowMs = { now }
        )

        session.consume(SseStreamEvent(event = "delta", field = "suggestion", delta = "先读题。"))
        now = 80L
        val doneUpdate = session.consume(SseStreamEvent(event = "done", done = true))

        assertNotNull(doneUpdate)
        assertEquals(StreamSessionState.Done, doneUpdate.state)
        assertTrue(doneUpdate.doneWithoutFinal)
        assertEquals("先读题。", doneUpdate.fieldsText["suggestion"])
    }

    @Test
    fun `reasoning field should be hidden by default`() {
        var now = 0L
        val session = StreamSession(
            throttleWindowMs = 10L,
            nowMs = { now }
        )
        session.consume(SseStreamEvent(event = "delta", field = "reasoning", delta = "内部推理"))
        now = 20L
        val update = session.flushPending()

        assertEquals(null, update)
        assertTrue(session.fieldText("reasoning").isBlank())
    }

    @Test
    fun `metrics should record firstDelta and fallback`() {
        var now = 0L
        val session = StreamSession(
            throttleWindowMs = 30L,
            nowMs = { now }
        )
        now = 35L
        session.consume(SseStreamEvent(event = "delta", field = "content", delta = "A"))
        session.markFallbackTriggered()

        val metrics = session.metrics()
        assertEquals(35L, metrics.firstDeltaMs)
        assertEquals(null, metrics.finalMs)
        assertTrue(metrics.fallbackTriggered)
    }
}
