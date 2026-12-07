package org.example.front.core.network

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.headersOf
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class HttpClientFactoryTest {
    @Test
    fun `adds one idempotency key to mutations and preserves explicit key`() = runBlocking {
        val observed = mutableListOf<String?>()
        val engine = MockEngine { request ->
            observed += request.headers["Idempotency-Key"]
            respond(
                content = "{}",
                status = HttpStatusCode.OK,
                headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            )
        }
        val client = ApiHttpClientFactory.create(engine)
        try {
            client.post("http://business.test/api/spaces") {
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
            client.post("http://business.test/api/spaces") {
                header("Idempotency-Key", "explicit-key")
                contentType(ContentType.Application.Json)
                setBody("{}")
            }
            client.get("http://business.test/api/test")

            assertNotNull(observed[0])
            assertEquals("explicit-key", observed[1])
            assertEquals(null, observed[2])
        } finally {
            client.close()
        }
    }
}
