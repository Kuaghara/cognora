package org.example.front.core.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class WebSocketTicketTest {
    @Test
    fun `issues ticket through authenticated business endpoint`() = runBlocking {
        var authorization: String? = null
        val engine = MockEngine { request ->
            authorization = request.headers[HttpHeaders.Authorization]
            respond(
                content = """
                    {
                      "code": 0,
                      "message": "OK",
                      "data": {
                        "ticket": "ticket-1",
                        "expiresAt": "2026-11-21T00:01:00Z"
                      },
                      "requestId": "req-ticket",
                      "timestamp": "2026-11-21T00:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = ApiHttpClientFactory.create(
            engine = engine,
            tokenProvider = object : AccessTokenProvider {
                override suspend fun currentAccessToken(): String = "access-token"
                override suspend fun refreshAfterUnauthorized(failedAccessToken: String?): String? = null
            },
        )
        try {
            val ticket = WebSocketTicketClient(
                httpClient = client,
                urls = ApiUrls("http://business.test"),
            ).issue(WebSocketPurpose.RECITE, "article-1")

            assertEquals("ticket-1", ticket.ticket)
            assertEquals("Bearer access-token", authorization)
        } finally {
            client.close()
        }
    }

    @Test
    fun `maps invalid websocket ticket error`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """
                    {
                      "code": 4012,
                      "message": "ticket used",
                      "data": null,
                      "requestId": "req-ticket",
                      "timestamp": "2026-11-21T00:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.Unauthorized,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = ApiHttpClientFactory.create(engine)
        try {
            val error = assertFailsWith<ApiException> {
                WebSocketTicketClient(client, ApiUrls("http://business.test"))
                    .issue(WebSocketPurpose.RECITE, "article-1")
            }
            assertEquals(ApiErrorKind.WEBSOCKET_TICKET_INVALID, error.error.kind)
            assertTrue(error.error.requiresLogin == false)
        } finally {
            client.close()
        }
    }
}