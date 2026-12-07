package org.example.front.core.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SseClientTest {
    @Test
    fun `parses data events and treats final as non terminal`() = runBlocking {
        val engine = sseEngine(
            """
                event: start
                data: {"event":"start","requestId":"req-1","seq":1,"timestamp":"2026-11-21T00:00:00Z"}

                event: delta
                data: {"event":"delta","seq":2,"delta":"hello"}

                event: final
                data: {"event":"final","seq":3,"result":{"reply":"hello"}}

                event: done
                data: {"event":"done","seq":4,"requestId":"req-1"}

                event: error
                data: {"event":"error","seq":5,"message":"must be ignored"}
            """.trimIndent()
        )
        val client = ApiHttpClientFactory.create(engine)
        try {
            val events = SseClient(client, ApiUrls("http://business.test")).stream("stream").toList()

            assertEquals(listOf("start", "delta", "final", "done"), events.map { it.event })
            assertFalse(events[2].terminal)
            assertTrue(events[3].terminal)
            assertEquals("req-1", events[0].requestId)
            assertEquals(4L, events[3].seq)
        } finally {
            client.close()
        }
    }

    @Test
    fun `flow cancellation closes collection without synthetic terminal`() = runBlocking {
        val engine = sseEngine(
            """
                event: start
                data: {"event":"start","seq":1}

                event: done
                data: {"event":"done","seq":2}
            """.trimIndent()
        )
        val client = ApiHttpClientFactory.create(engine)
        try {
            val first = SseClient(client, ApiUrls("http://business.test")).stream("stream").first()
            assertEquals("start", first.event)
            assertFalse(first.terminal)
        } finally {
            client.close()
        }
    }

    @Test
    fun `missing terminal is a protocol failure`() = runBlocking {
        val engine = sseEngine(
            """
                event: delta
                data: {"event":"delta","seq":1,"delta":"partial"}
            """.trimIndent()
        )
        val client = ApiHttpClientFactory.create(engine)
        try {
            assertFailsWith<SseProtocolException> {
                SseClient(client, ApiUrls("http://business.test")).stream("stream").toList()
            }
            Unit
        } finally {
            client.close()
        }
    }

    @Test
    fun `sse timeout cancels waiting for data`() = runBlocking {
        val engine = MockEngine {
            delay(500)
            respond(
                content = "event: done\ndata: {\"event\":\"done\",\"seq\":1}\n\n",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
            )
        }
        val client = ApiHttpClientFactory.create(engine)
        try {
            val error = assertFailsWith<SseProtocolException> {
                SseClient(
                    httpClient = client,
                    urls = ApiUrls("http://business.test"),
                    timeoutMillis = 50,
                ).stream("stream").toList()
            }
            assertTrue(error.message?.contains("超时") == true)
            Unit
        } finally {
            client.close()
        }
    }

    private fun sseEngine(body: String): MockEngine = MockEngine {
        respond(
            content = body,
            status = HttpStatusCode.OK,
            headers = headersOf(HttpHeaders.ContentType, ContentType.Text.EventStream.toString()),
        )
    }
}
