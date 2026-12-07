package org.example.front.core.network

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.HttpClientEngine
import io.ktor.client.plugins.HttpSend
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.plugin
import io.ktor.client.plugins.sse.SSE
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.serialization.kotlinx.json.json
import io.ktor.util.AttributeKey
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlin.random.Random

/** Supplies access tokens and owns refresh de-duplication. */
interface AccessTokenProvider {
    suspend fun currentAccessToken(): String?

    /**
     * Refreshes only if [failedAccessToken] is still the current token.
     * Multiple concurrent callers must share one refresh operation.
     */
    suspend fun refreshAfterUnauthorized(failedAccessToken: String?): String?
}

object AuthRequestOptions {
    /** The request supplies its own bearer material, such as a WebSocket ticket. */
    val SkipBearer: AttributeKey<Boolean> = AttributeKey("ZhijianSkipBearer")

    /** Refresh and login requests must never recursively trigger another refresh. */
    val SkipRefresh: AttributeKey<Boolean> = AttributeKey("ZhijianSkipRefresh")
}

object ApiHttpClientFactory {
    fun create(
        engine: HttpClientEngine? = null,
        tokenProvider: AccessTokenProvider? = null,
        json: Json = ApiJson.default,
        requestTimeoutMillis: Long = 35_000,
        connectTimeoutMillis: Long = 10_000,
        socketTimeoutMillis: Long = 35_000,
    ): HttpClient {
        val configure: HttpClientConfig<*>.() -> Unit = {
            expectSuccess = false
            install(ContentNegotiation) {
                json(json)
            }
            install(HttpTimeout) {
                this.requestTimeoutMillis = requestTimeoutMillis
                this.connectTimeoutMillis = connectTimeoutMillis
                this.socketTimeoutMillis = socketTimeoutMillis
            }
            install(SSE)
            install(WebSockets) {
                pingIntervalMillis = 25_000
            }
        }

        val client = if (engine == null) {
            HttpClient(configure)
        } else {
            HttpClient(engine, configure)
        }
        client.installIdempotencyKeys()
        if (tokenProvider != null) {
            client.installBearerAuthentication(tokenProvider)
        }
        return client
    }

    private fun HttpClient.installIdempotencyKeys() {
        plugin(HttpSend).intercept { request ->
            if (
                request.headers[IdempotencyKeyHeader] == null &&
                request.method in setOf(HttpMethod.Post, HttpMethod.Put, HttpMethod.Patch, HttpMethod.Delete)
            ) {
                request.headers[IdempotencyKeyHeader] =
                    "client-${Random.nextLong().toULong().toString(16)}"
            }
            execute(request)
        }
    }

    private fun HttpClient.installBearerAuthentication(provider: AccessTokenProvider) {
        plugin(HttpSend).intercept { request ->
            val skipBearer = request.attributes.getOrNull(AuthRequestOptions.SkipBearer) == true
            val skipRefresh = request.attributes.getOrNull(AuthRequestOptions.SkipRefresh) == true
            val failedToken = if (!skipBearer) {
                provider.currentAccessToken()?.also { token ->
                    if (request.headers[HttpHeaders.Authorization] == null) {
                        request.headers[HttpHeaders.Authorization] = "Bearer $token"
                    }
                }
            } else {
                null
            }

            var call = execute(request)
            if (
                call.response.status != HttpStatusCode.Unauthorized ||
                skipBearer ||
                skipRefresh ||
                !request.canRetryAfterUnauthorized()
            ) {
                return@intercept call
            }

            val refreshedToken = try {
                provider.refreshAfterUnauthorized(failedToken)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                call.response.bodyAsChannel().cancel(CancellationException("Discard unauthorized response before retry"))
                throw error
            }

            if (refreshedToken.isNullOrBlank() || refreshedToken == failedToken) {
                return@intercept call
            }

            call.response.bodyAsChannel().cancel(CancellationException("Discard unauthorized response before retry"))
            request.headers[HttpHeaders.Authorization] = "Bearer $refreshedToken"
            call = execute(request)
            call
        }
    }
}

private const val IdempotencyKeyHeader = "Idempotency-Key"

private fun io.ktor.client.request.HttpRequestBuilder.canRetryAfterUnauthorized(): Boolean {
    return method == HttpMethod.Get ||
        method == HttpMethod.Head ||
        headers.contains("Idempotency-Key")
}
