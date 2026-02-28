package org.example.front.network

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.plugins.*
import io.ktor.client.plugins.contentnegotiation.*
import io.ktor.client.plugins.logging.*
import io.ktor.client.request.*
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.serialization.kotlinx.json.*
import kotlinx.serialization.json.Json
import org.example.front.model.*

// 统一后端请求入口：
// - 负责 Ktor 配置（超时、日志、序列化）
// - 负责 ApiEnvelope 解包
// - 负责统一错误格式
class EduApiClient(private val baseUrl: String) {
    private val json = Json { ignoreUnknownKeys = true }

    private val client = HttpClient {
        install(ContentNegotiation) {
            json(json)
        }
        install(HttpTimeout) {
            requestTimeoutMillis = 10_000
            connectTimeoutMillis = 10_000
            socketTimeoutMillis = 10_000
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
            // 设置默认根地址，调用时只需传 path。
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

    suspend fun getProfile(userId: Long): Result<UserProfile> =
        get("/api/auth/profile?userId=$userId")

    suspend fun assistantChat(request: AssistantChatRequest): Result<AssistantChatResult> =
        post("/api/assistant/chat", request)

    suspend fun getWrongBook(userId: Long): Result<List<WrongBookItem>> =
        get("/api/wrongbook?userId=$userId")

    suspend fun getRecommendations(userId: Long): Result<List<RecommendationItem>> =
        get("/api/recommendations?userId=$userId")

    suspend fun getWeeklyReport(userId: Long): Result<WeeklyReport> =
        get("/api/reports/weekly?userId=$userId")

    private suspend inline fun <reified Req : Any, reified Res : Any> post(path: String, request: Req): Result<Res> {
        return runCatching {
            // 所有后端接口都返回 ApiEnvelope。
            val envelope = client.post(path) {
                contentType(ContentType.Application.Json)
                setBody(request)
            }.body<ApiEnvelope<Res>>()

            // code != 0 或 data 缺失都当作失败处理。
            if (envelope.code != 0 || envelope.data == null) {
                throw IllegalStateException("${envelope.message} (code=${envelope.code}, requestId=${envelope.requestId})")
            }
            envelope.data
        }
    }

    private suspend inline fun <reified Res : Any> get(path: String): Result<Res> {
        return runCatching {
            val envelope = client.get(path).body<ApiEnvelope<Res>>()
            if (envelope.code != 0 || envelope.data == null) {
                throw IllegalStateException("${envelope.message} (code=${envelope.code}, requestId=${envelope.requestId})")
            }
            envelope.data
        }
    }
}
