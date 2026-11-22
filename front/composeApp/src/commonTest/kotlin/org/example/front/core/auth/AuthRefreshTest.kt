package org.example.front.core.auth

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.get
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.example.front.core.network.requireApiData
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class AuthRefreshTest {
    @Test
    fun `401 refreshes once rotates refresh token and retries with new bearer`() = runBlocking {
        val storage = FakeTokenStorage(session("old-access", "old-refresh"))
        var refreshCalls = 0
        var protectedCalls = 0
        val engine = tokenAwareEngine(
            onRefresh = { refreshCalls += 1 },
            onProtected = { protectedCalls += 1 },
        )
        val api = AuthenticatedApiClient.create(
            storage = storage,
            deviceIdProvider = FixedDeviceIdProvider("android-test"),
            engine = engine,
            baseUrl = "http://business.test",
        )

        try {
            val body = api.httpClient
                .get(api.urls.api("protected"))
                .requireApiData<String>()

            assertEquals("ok", body)
            assertEquals(1, refreshCalls)
            assertEquals(2, protectedCalls)
            assertEquals("new-access", storage.current?.accessToken)
            assertEquals("new-refresh", storage.current?.refreshToken)
        } finally {
            api.close()
        }
    }

    @Test
    fun `concurrent 401s share a single refresh request`() = runBlocking {
        val storage = FakeTokenStorage(session("old-access", "old-refresh"))
        var refreshCalls = 0
        val engine = tokenAwareEngine(onRefresh = { refreshCalls += 1 })
        val api = AuthenticatedApiClient.create(
            storage = storage,
            deviceIdProvider = FixedDeviceIdProvider("android-test"),
            engine = engine,
            baseUrl = "http://business.test",
        )

        try {
            val results = coroutineScope {
                (1..8).map {
                    async(Dispatchers.Default) {
                        api.httpClient
                            .get(api.urls.api("protected"))
                            .requireApiData<String>()
                    }
                }.awaitAll()
            }

            assertEquals(List(8) { "ok" }, results)
            assertEquals(1, refreshCalls)
            assertEquals("new-refresh", storage.current?.refreshToken)
        } finally {
            api.close()
        }
    }

    private fun tokenAwareEngine(
        onRefresh: () -> Unit,
        onProtected: () -> Unit = {},
    ): MockEngine {
        return MockEngine { request ->
            when (request.url.encodedPath) {
                "/api/auth/refresh" -> {
                    onRefresh()
                    delay(80)
                    respondEnvelope(
                        """
                            {
                              "accessToken": "new-access",
                              "refreshToken": "new-refresh",
                              "accessTokenExpiresIn": 900,
                              "user": {
                                "publicId": "usr_1",
                                "username": "demo",
                                "displayName": "Demo",
                                "avatarKey": "book",
                                "grade": "考研"
                              }
                            }
                        """.trimIndent()
                    )
                }

                "/api/protected" -> {
                    onProtected()
                    if (request.headers[HttpHeaders.Authorization] == "Bearer new-access") {
                        respondEnvelope("\"ok\"")
                    } else {
                        respond(
                            content = """
                                {
                                  "code": 4010,
                                  "message": "expired",
                                  "data": null,
                                  "requestId": "req-401",
                                  "timestamp": "2026-11-21T00:00:00Z"
                                }
                            """.trimIndent(),
                            status = HttpStatusCode.Unauthorized,
                            headers = jsonHeaders(),
                        )
                    }
                }

                else -> error("unexpected path: ${request.url.encodedPath}")
            }
        }
    }

    private fun io.ktor.client.engine.mock.MockRequestHandleScope.respondEnvelope(data: String) = respond(
        content = """
            {
              "code": 0,
              "message": "OK",
              "data": $data,
              "requestId": "req-ok",
              "timestamp": "2026-11-21T00:00:00Z"
            }
        """.trimIndent(),
        status = HttpStatusCode.OK,
        headers = jsonHeaders(),
    )

    private fun jsonHeaders() = headersOf(
        HttpHeaders.ContentType,
        ContentType.Application.Json.toString(),
    )

    private fun session(accessToken: String, refreshToken: String) = AuthSession(
        accessToken = accessToken,
        refreshToken = refreshToken,
        accessTokenExpiresIn = 900,
        user = AuthUser("usr_1", "demo", "Demo", "book", "考研"),
    )
}

private class FakeTokenStorage(initial: AuthSession) : SecureTokenStorage {
    var current: AuthSession? = initial

    override suspend fun readSession(): AuthSession? = current

    override suspend fun saveSession(session: AuthSession) {
        current = session
    }

    override suspend fun clearSession() {
        current = null
    }
}

private class FixedDeviceIdProvider(private val value: String) : DeviceIdProvider {
    override suspend fun getOrCreateDeviceId(): String = value
}