package org.example.front.core.network

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.serialization.Serializable

@Serializable
data class WebSocketTicketRequest(
    val purpose: String,
    val resourceId: String = "",
)

@Serializable
data class WebSocketTicket(
    val ticket: String,
    val expiresAt: String,
)

enum class WebSocketPurpose {
    RECITE,
    READING,
    ASSISTANT,
}

class WebSocketTicketClient(
    private val httpClient: HttpClient,
    private val urls: ApiUrls = ApiUrls(),
) {
    suspend fun issue(
        purpose: WebSocketPurpose,
        resourceId: String,
    ): WebSocketTicket {
        return httpClient.post(urls.api("auth/ws-ticket")) {
            contentType(ContentType.Application.Json)
            setBody(WebSocketTicketRequest(purpose.name, resourceId))
        }.requireApiData()
    }
}

/**
 * Establishes a business-api WebSocket with a fresh one-time ticket in the
 * Authorization header. The ticket is never placed in the URL or persisted.
 */
class WebSocketConnector(
    private val httpClient: HttpClient,
    private val ticketClient: WebSocketTicketClient,
    private val urls: ApiUrls = ApiUrls(),
) {
    suspend fun connect(
        path: String,
        purpose: WebSocketPurpose,
        resourceId: String,
        block: suspend DefaultClientWebSocketSession.() -> Unit,
    ) {
        val ticket = ticketClient.issue(purpose, resourceId).ticket
        httpClient.webSocket(
            urlString = urls.websocket(path),
            request = {
                attributes.put(AuthRequestOptions.SkipBearer, true)
                header(HttpHeaders.Authorization, "Bearer $ticket")
                header("X-WS-Resource-ID", resourceId)
            },
            block = block,
        )
    }
}
