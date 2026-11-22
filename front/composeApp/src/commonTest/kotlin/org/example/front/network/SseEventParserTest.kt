package org.example.front.network

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class SseEventParserTest {

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `parse start stage delta done events`() {
        val start = SseEventParser.parse(
            json = json,
            eventName = "start",
            rawData = """{"event":"start","message":"begin"}"""
        )
        val stage = SseEventParser.parse(
            json = json,
            eventName = "stage",
            rawData = """{"event":"stage","stage":"router","progress":"step1"}"""
        )
        val delta = SseEventParser.parse(
            json = json,
            eventName = "delta",
            rawData = """{"event":"delta","field":"content","text":"hello"}"""
        )
        val done = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = """{"event":"done","payload":{"reply":"ok"},"done":true}"""
        )

        assertEquals("start", start.event)
        assertEquals("stage", stage.event)
        assertEquals("delta", delta.event)
        assertEquals("content", delta.field)
        assertEquals("hello", delta.delta)
        assertEquals("done", done.event)
        assertTrue(done.done)
        assertNotNull(done.payload)
    }

    @Test
    fun `parse old progress final and done markers`() {
        val progress = SseEventParser.parse(
            json = json,
            eventName = "meta",
            rawData = """{"event":"progress","status":"planning"}"""
        )
        val final = SseEventParser.parse(
            json = json,
            eventName = "final",
            rawData = """{"event":"final","data":{"reply":"legacy"}}"""
        )
        val doneMarker = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = "[DONE]"
        )

        assertEquals("stage", progress.event)
        assertEquals("planning", progress.progress)
        assertEquals("done", final.event)
        assertTrue(final.done)
        assertNotNull(final.payload)
        assertTrue(doneMarker.done)
    }

    @Test
    fun `preserve waiting terminal resource and cancellation state`() {
        val waiting = SseEventParser.parse(
            json = json,
            eventName = "input_required",
            rawData = """
                {
                  "event":"input_required",
                  "resourceId":"quick-1",
                  "result":{"kind":"INPUT","prompt":"请补充"}
                }
            """.trimIndent()
        )
        val cancelled = SseEventParser.parse(
            json = json,
            eventName = "cancelled",
            rawData = """{"event":"cancelled","message":"已取消"}"""
        )

        assertEquals("input_required", waiting.event)
        assertTrue(waiting.done)
        assertEquals("quick-1", waiting.resourceId)
        assertNotNull(waiting.payload)
        assertEquals("cancelled", cancelled.event)
        assertTrue(cancelled.done)
        assertTrue(cancelled.isCancelled)
    }

    @Test
    fun `parse done payload with multiple nested shapes`() {
        val payloadDirect = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = """{"event":"done","done":true,"payload":{"reply":"direct"}}"""
        )
        val payloadResult = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = """{"event":"done","done":true,"payload":{"result":{"reply":"payload-result"}}}"""
        )
        val payloadFinal = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = """{"event":"done","done":true,"payload":{"final":{"reply":"payload-final"}}}"""
        )
        val payloadDataResult = SseEventParser.parse(
            json = json,
            eventName = "done",
            rawData = """{"event":"done","done":true,"payload":{"data":{"result":{"reply":"payload-data-result"}}}}"""
        )

        assertTrue(payloadDirect.done)
        assertTrue(payloadResult.done)
        assertTrue(payloadFinal.done)
        assertTrue(payloadDataResult.done)
        assertEquals("direct", nestedReply(payloadDirect.payload))
        assertEquals("payload-result", nestedReply(payloadResult.payload))
        assertEquals("payload-final", nestedReply(payloadFinal.payload))
        assertEquals("payload-data-result", nestedReply(payloadDataResult.payload))
    }

    @Test
    fun `parse error and keep message`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "error",
            rawData = """{"event":"error","error":"service broken","done":true}"""
        )

        assertEquals("error", event.event)
        assertTrue(event.isError)
        assertEquals("service broken", event.error)
        assertTrue(event.done)
    }

    @Test
    fun `parse agent payload channel and text delta`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "delta",
            rawData = """
                {
                  "event":"delta",
                  "payload":{
                    "channel":"agent",
                    "field":"content",
                    "agentId":"solver-1",
                    "agentName":"Solver",
                    "text":"先分析题意"
                  }
                }
            """.trimIndent()
        )

        assertEquals("delta", event.event)
        assertEquals("agent", event.channel)
        assertEquals("content", event.field)
        assertEquals("solver-1", event.agentId)
        assertEquals("Solver", event.agentName)
        assertEquals("先分析题意", event.delta)
    }

    @Test
    fun `fallback when raw text frame`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "delta",
            rawData = "plain text chunk"
        )

        assertEquals("delta", event.event)
        assertEquals("plain text chunk", event.delta)
        assertFalse(event.done)
    }

    @Test
    fun `ignore control frame token from named stream event`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = "solver_stream",
            rawData = "solver_stream"
        )

        assertEquals("stage", event.event)
        assertEquals(null, event.delta)
        assertEquals(null, event.message)
        assertFalse(event.done)
    }

    private fun nestedReply(payload: JsonElement?): String? {
        val root = payload as? JsonObject ?: return null
        return root.stringValue("reply")
            ?: (root["result"] as? JsonObject)?.stringValue("reply")
            ?: (root["final"] as? JsonObject)?.stringValue("reply")
            ?: ((root["data"] as? JsonObject)?.get("result") as? JsonObject)?.stringValue("reply")
    }

    private fun JsonObject.stringValue(key: String): String? {
        return (this[key] as? JsonPrimitive)?.contentOrNull
    }

    @Test
    fun `error false boolean is not treated as error`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = null,
            rawData = """{"event":"delta","error":false,"message":"ok"}"""
        )
        assertFalse(event.isError, "boolean false should not trigger isError")
    }

    @Test
    fun `error true boolean triggers isError`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = null,
            rawData = """{"event":"delta","error":true,"message":"fail"}"""
        )
        assertTrue(event.isError)
    }

    @Test
    fun `errorMessage string still triggers isError`() {
        val event = SseEventParser.parse(
            json = json,
            eventName = null,
            rawData = """{"event":"delta","errorMessage":"something broke"}"""
        )
        assertTrue(event.isError)
        assertEquals("something broke", event.error)
    }
}
