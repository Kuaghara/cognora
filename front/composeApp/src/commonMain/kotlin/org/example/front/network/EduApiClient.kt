package org.example.front.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.ClientRequestException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.ResponseException
import io.ktor.client.plugins.ServerResponseException
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.logging.LogLevel
import io.ktor.client.plugins.logging.Logger
import io.ktor.client.plugins.logging.Logging
import io.ktor.client.request.get
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.network.sockets.SocketTimeoutException
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import org.example.front.model.ApiEnvelope
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.LoginRequest
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.model.RecommendationItem
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.model.RegisterRequest
import org.example.front.model.UserProfile
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookItem

class EduApiClient(private val baseUrl: String) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient {
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 35_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 35_000
        }
        install(Logging) {
            level = LogLevel.INFO
            logger = object : Logger {
                override fun log(message: String) {
                    println("[Ktor] $message")
                }
            }
        }
        defaultRequest {
            url(baseUrl)
        }
    }

    suspend fun analyzePhoto(request: PhotoAnalyzeRequest): Result<PhotoAnalyzeResult> =
        post("/api/analyze/photo", request)

    suspend fun analyzeRecite(request: ReciteAnalyzeRequest): Result<ReciteAnalyzeResult> =
        post("/api/analyze/recite", request)

    suspend fun register(request: RegisterRequest): Result<UserProfile> =
        post("/api/auth/register", request)

    suspend fun login(request: LoginRequest): Result<UserProfile> =
        post("/api/auth/login", request)

    suspend fun assistantChat(request: AssistantChatRequest): Result<AssistantChatResult> =
        post("/api/assistant/chat", request)

    suspend fun getWrongBook(userId: Long): Result<List<WrongBookItem>> =
        get("/api/wrongbook?userId=$userId")

    suspend fun getRecommendations(userId: Long): Result<List<RecommendationItem>> =
        get("/api/recommendations?userId=$userId")

    suspend fun getWeeklyReport(userId: Long): Result<WeeklyReport> =
        get("/api/reports/weekly?userId=$userId")

    private suspend inline fun <reified Req : Any, reified Res : Any> post(
        path: String,
        request: Req
    ): Result<Res> {
        return try {
            val envelope = client.post(path) {
                contentType(ContentType.Application.Json)
                setBody(request)
            }.body<ApiEnvelope<Res>>()

            if (envelope.code != 0 || envelope.data == null) {
                throw IllegalStateException(
                    "${envelope.message} (code=${envelope.code}, requestId=${envelope.requestId})"
                )
            }
            Result.success(envelope.data)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(IllegalStateException(mapErrorMessage(error), error))
        }
    }

    private suspend inline fun <reified Res : Any> get(path: String): Result<Res> {
        return try {
            val envelope = client.get(path).body<ApiEnvelope<Res>>()
            if (envelope.code != 0 || envelope.data == null) {
                throw IllegalStateException(
                    "${envelope.message} (code=${envelope.code}, requestId=${envelope.requestId})"
                )
            }
            Result.success(envelope.data)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(IllegalStateException(mapErrorMessage(error), error))
        }
    }

    private fun mapErrorMessage(error: Throwable): String {
        return when (error) {
            is HttpRequestTimeoutException, is SocketTimeoutException ->
                "请求超时，请稍后重试"

            is ClientRequestException ->
                "请求参数错误（${error.response.status.value}）"

            is ServerResponseException ->
                "服务暂时不可用（${error.response.status.value}）"

            is ResponseException ->
                "网络请求失败（${error.response.status.value}）"

            else -> error.message?.takeIf { it.isNotBlank() }
                ?: "网络请求失败，请检查网络或服务状态"
        }
    }
}
