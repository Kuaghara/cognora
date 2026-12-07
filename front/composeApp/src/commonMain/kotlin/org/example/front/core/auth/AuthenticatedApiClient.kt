package org.example.front.core.auth

import io.ktor.client.HttpClient
import io.ktor.client.engine.HttpClientEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import org.example.front.core.network.AccessTokenProvider
import org.example.front.core.network.ApiHttpClientFactory
import org.example.front.core.network.ApiJson
import org.example.front.core.network.ApiUrls
import org.example.front.core.network.SseClient
import org.example.front.core.network.WebSocketConnector
import org.example.front.core.network.WebSocketTicketClient

/**
 * Owns exactly one authenticated Ktor HttpClient. DI should create this once
 * and reuse it for all REST, SSE and WebSocket work.
 */
class AuthenticatedApiClient private constructor(
    val httpClient: HttpClient,
    val urls: ApiUrls,
    val tokenRefresher: TokenRefresher,
    val sessionExpiredEvents: SharedFlow<Unit>,
) : AutoCloseable {
    val sseClient: SseClient = SseClient(httpClient, urls)

    val webSocketTicketClient: WebSocketTicketClient = WebSocketTicketClient(httpClient, urls)

    val webSocketConnector: WebSocketConnector = WebSocketConnector(
        httpClient = httpClient,
        ticketClient = webSocketTicketClient,
        urls = urls,
    )

    override fun close() {
        httpClient.close()
    }

    companion object {
        fun create(
            storage: SecureTokenStorage,
            deviceIdProvider: DeviceIdProvider,
            engine: HttpClientEngine? = null,
            baseUrl: String = org.example.front.core.network.ApiConfig.backendBaseUrl,
            json: Json = ApiJson.default,
        ): AuthenticatedApiClient {
            val urls = ApiUrls(baseUrl)
            val delegate = DelegatingAccessTokenProvider()
            val sessionExpiredEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
            val httpClient = ApiHttpClientFactory.create(
                engine = engine,
                tokenProvider = delegate,
                json = json,
            )
            val tokenRefresher = TokenRefresher(
                storage = storage,
                deviceIdProvider = deviceIdProvider,
                authApi = KtorAuthApi(httpClient, urls),
                onSessionExpired = {
                    sessionExpiredEvents.tryEmit(Unit)
                },
            )
            delegate.delegate = tokenRefresher
            return AuthenticatedApiClient(
                httpClient,
                urls,
                tokenRefresher,
                sessionExpiredEvents,
            )
        }
    }
}

private class DelegatingAccessTokenProvider : AccessTokenProvider {
    lateinit var delegate: AccessTokenProvider

    override suspend fun currentAccessToken(): String? = delegate.currentAccessToken()

    override suspend fun refreshAfterUnauthorized(failedAccessToken: String?): String? {
        return delegate.refreshAfterUnauthorized(failedAccessToken)
    }
}

/** Optional process-wide singleton for app composition. */
object SharedAuthenticatedApiClient {
    private val mutex = Mutex()
    private var instance: AuthenticatedApiClient? = null

    suspend fun getOrCreate(
        storage: SecureTokenStorage,
        deviceIdProvider: DeviceIdProvider,
        engine: HttpClientEngine? = null,
    ): AuthenticatedApiClient = mutex.withLock {
        instance ?: AuthenticatedApiClient.create(
            storage = storage,
            deviceIdProvider = deviceIdProvider,
            engine = engine,
        ).also { instance = it }
    }

    suspend fun clear() {
        mutex.withLock {
            try {
                instance?.close()
            } finally {
                instance = null
            }
        }
    }
}
