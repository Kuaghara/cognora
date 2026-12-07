package org.example.front.core.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import org.example.front.BuildKonfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ApiEnvelopeTest {
    @Test
    fun `base URL comes from BuildKonfig business endpoint`() {
        assertEquals(BuildKonfig.BACKEND_BASE_URL.trimEnd('/'), ApiConfig.backendBaseUrl)
        assertTrue(ApiConfig.apiBaseUrl.endsWith("/api"))
    }

    @Test
    fun `maps contract error envelope and request id`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = """
                    {
                      "code": 4091,
                      "message": "no active learning space",
                      "data": null,
                      "requestId": "req-4091",
                      "timestamp": "2026-11-21T00:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.Conflict,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = ApiHttpClientFactory.create(engine)
        try {
            val response = client.get("http://business.test/api/spaces/current")
            val error = assertFailsWith<ApiException> {
                response.requireApiData<String>()
            }

            assertEquals(ApiErrorKind.NO_ACTIVE_SPACE, error.error.kind)
            assertEquals(4091, error.error.code)
            assertEquals(409, error.error.httpStatus)
            assertEquals("req-4091", error.error.requestId)
            assertTrue(error.error.isNoActiveSpace)
            assertTrue(error.isNoActiveSpace())
        } finally {
            client.close()
        }
    }

    @Test
    fun `maps undocumented status without an envelope`() = runBlocking {
        val engine = MockEngine {
            respond(
                content = "gateway down",
                status = HttpStatusCode.BadGateway,
            )
        }
        val client = ApiHttpClientFactory.create(engine)
        try {
            val response = client.get("http://business.test/api/health")
            val error = assertFailsWith<ApiException> {
                response.requireApiData<String>()
            }
            assertEquals(ApiErrorKind.UPSTREAM_FAILURE, error.error.kind)
            assertEquals(502, error.error.httpStatus)
        } finally {
            client.close()
        }
    }

    @Test
    fun `maps write dedup 4092 to friendly Chinese message without retry`() = runBlocking {
        var requestCount = 0
        val engine = MockEngine {
            requestCount += 1
            respond(
                content = """
                    {
                      "code": 4092,
                      "message": "duplicate key",
                      "data": null,
                      "requestId": "req-4092",
                      "timestamp": "2026-12-04T00:00:00Z"
                    }
                """.trimIndent(),
                status = HttpStatusCode.Conflict,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
            )
        }
        val client = ApiHttpClientFactory.create(engine)
        try {
            val response = client.post("http://business.test/api/plans") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
            val error = assertFailsWith<ApiException> {
                response.requireApiData<String>()
            }

            assertEquals(1, requestCount)
            assertEquals(ApiErrorKind.IDEMPOTENCY_CONFLICT, error.error.kind)
            assertEquals(4092, error.error.code)
            assertEquals(409, error.error.httpStatus)
            assertEquals("请勿重复提交", error.error.message)
            assertEquals("请勿重复提交", error.message)
            assertTrue(error.error.isDedupConflict)
            assertTrue(error.isDedupConflict())
        } finally {
            client.close()
        }
    }
}