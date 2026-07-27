package org.example.front.network

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.network.sockets.SocketTimeoutException as KtorSocketTimeoutException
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
import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.preparePost
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.utils.io.readUTF8Line
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import org.example.front.model.ApiEnvelope
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.DeletePlanResponse
import org.example.front.model.LoginRequest
import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.RecommendationItem
import org.example.front.model.ReciteArticleCreateRequest
import org.example.front.model.ReciteArticleItem
import org.example.front.model.ReciteArticleUpdateRequest
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.model.RegisterRequest
import org.example.front.model.SpaceActivateRequest
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceFeatureData
import org.example.front.model.SpaceFeatureDataUpdateRequest
import org.example.front.model.SpaceCreateRequest
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.model.SseStreamEvent
import org.example.front.model.StudyPlanItem
import org.example.front.model.UserProfile
import org.example.front.model.WeekPlansResponse
import org.example.front.model.WeeklyReport
import org.example.front.model.WrongBookAddRequest
import org.example.front.model.WrongBookItem
import org.example.front.model.WrongBookUpdateRequest

/**
 * 教育 API 客户端，封装所有后端 HTTP 接口调用。
 *
 * ## 职责
 * - 提供类型安全的 REST API 调用方法（GET/POST/PUT/PATCH/DELETE）
 * - 管理 Ktor HttpClient 实例（超时、日志、JSON 序列化）
 * - 统一处理后端 ApiEnvelope 包装解包及错误映射
 * - 支持 SSE 流式接口的消费
 */
class EduApiClient(private val baseUrl: String) {
    private companion object {
        private const val PHOTO_ANALYZE_TIMEOUT_MILLIS = 70_000L
        private const val PHOTO_STREAM_TIMEOUT_MILLIS = 90_000L
        private const val RECITE_STREAM_TIMEOUT_MILLIS = 90_000L
        private const val ASSISTANT_STREAM_TIMEOUT_MILLIS = 120_000L
        private const val WRONG_BOOK_ADD_TIMEOUT_MILLIS = 25_000L
        private const val RECOMMENDATION_GENERATE_TIMEOUT_MILLIS = 30_000L
    }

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

    /** 发送照片判题请求（非流式），返回结构化判题结果。 */
    suspend fun analyzePhoto(request: PhotoAnalyzeRequest): Result<PhotoAnalyzeResult> =
        post(
            path = "/api/analyze/photo",
            request = request,
            requestTimeoutMillis = PHOTO_ANALYZE_TIMEOUT_MILLIS
        )

    /** 发送背诵评测请求（非流式），返回结构化评测结果。 */
    suspend fun analyzeRecite(request: ReciteAnalyzeRequest): Result<ReciteAnalyzeResult> =
        post("/api/analyze/recite", request)

    /** SSE 流式调用 AI 助学团聊，逐事件回调 onEvent。 */
    suspend fun streamAssistantChat(
        request: AssistantChatRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = streamPostEvents(
        path = "/api/assistant/chat/stream",
        request = request,
        requestTimeoutMillis = ASSISTANT_STREAM_TIMEOUT_MILLIS,
        onEvent = onEvent
    )

    /** SSE 流式调用照片判题，逐事件回调 onEvent。 */
    suspend fun streamPhotoAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = streamPostEvents(
        path = "/api/analyze/photo/stream",
        request = request,
        requestTimeoutMillis = PHOTO_STREAM_TIMEOUT_MILLIS,
        onEvent = onEvent
    )

    /** SSE 流式调用背诵评测，逐事件回调 onEvent。 */
    suspend fun streamReciteAnalyze(
        request: ReciteAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> = streamPostEvents(
        path = "/api/analyze/recite/stream",
        request = request,
        requestTimeoutMillis = RECITE_STREAM_TIMEOUT_MILLIS,
        onEvent = onEvent
    )

    /** 获取用户的背诵文章列表。 */
    suspend fun getReciteArticles(userId: Long): Result<List<ReciteArticleItem>> =
        get("/api/recite/articles?userId=$userId")

    /** 创建背诵文章（参数形式）。 */
    suspend fun createReciteArticle(userId: Long, title: String, content: String): Result<ReciteArticleItem> =
        createReciteArticle(
            ReciteArticleCreateRequest(
                userId = userId,
                title = title,
                content = content
            )
        )

    /** 创建背诵文章（请求体形式）。 */
    suspend fun createReciteArticle(request: ReciteArticleCreateRequest): Result<ReciteArticleItem> =
        post("/api/recite/articles", request)

    /** 更新背诵文章（参数形式）。 */
    suspend fun updateReciteArticle(
        articleId: Long,
        userId: Long,
        title: String,
        content: String
    ): Result<ReciteArticleItem> = updateReciteArticle(
        articleId = articleId,
        request = ReciteArticleUpdateRequest(
            userId = userId,
            title = title,
            content = content
        )
    )

    /** 更新背诵文章（请求体形式）。 */
    suspend fun updateReciteArticle(articleId: Long, request: ReciteArticleUpdateRequest): Result<ReciteArticleItem> =
        put("/api/recite/articles/$articleId", request)

    /** 删除背诵文章。 */
    suspend fun deleteReciteArticle(articleId: Long, userId: Long): Result<Unit> =
        delete("/api/recite/articles/$articleId?userId=$userId")

    /** 用户注册。 */
    suspend fun register(request: RegisterRequest): Result<UserProfile> =
        post("/api/auth/register", request)

    /** 用户登录。 */
    suspend fun login(request: LoginRequest): Result<UserProfile> =
        post("/api/auth/login", request)

    /** 更新用户资料。 */
    suspend fun updateProfile(request: ProfileUpdateRequest): Result<UserProfile> =
        patch(path = "/api/auth/profile", request = request)

    /** 获取用户的所有学习空间列表。 */
    suspend fun getSpaces(userId: Long): Result<List<SpaceItem>> =
        get("/api/spaces?userId=$userId")

    /** 获取用户当前激活的学习空间。 */
    suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> =
        get("/api/spaces/current?userId=$userId")

    /** 获取学习空间模板列表。 */
    suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>> =
        get("/api/spaces/templates?userId=$userId")

    /** 获取指定空间的助教人设信息。 */
    suspend fun getSpaceAssistantPersona(spaceId: Long, userId: Long): Result<SpaceAssistantPersona> =
        get("/api/spaces/$spaceId/assistant-persona?userId=$userId")

    /** 更新指定空间的助教人设信息。 */
    suspend fun updateSpaceAssistantPersona(
        spaceId: Long,
        request: SpaceAssistantPersonaUpdateRequest
    ): Result<SpaceAssistantPersona> = put(
        path = "/api/spaces/$spaceId/assistant-persona",
        request = request
    )

    /** 获取指定空间的精选资料列表。 */
    suspend fun getSpaceCuratedContent(spaceId: Long, userId: Long): Result<List<SpaceCuratedContentItem>> =
        get("/api/spaces/$spaceId/curated-content?userId=$userId")

    /** 获取指定空间的工作区配置。 */
    suspend fun getSpaceWorkspaceConfig(spaceId: Long, userId: Long): Result<SpaceWorkspaceConfig> =
        get("/api/spaces/$spaceId/workspace-config?userId=$userId")

    /** 更新指定空间的工作区配置。 */
    suspend fun updateSpaceWorkspaceConfig(
        spaceId: Long,
        request: SpaceWorkspaceConfigUpdateRequest
    ): Result<SpaceWorkspaceConfig> = put(
        path = "/api/spaces/$spaceId/workspace-config",
        request = request
    )

    /** 获取指定空间的功能特性数据。 */
    suspend fun getSpaceFeatureData(
        spaceId: Long,
        userId: Long,
        featureCode: String
    ): Result<SpaceFeatureData> = get("/api/spaces/$spaceId/feature-data/$featureCode?userId=$userId")

    /** 更新指定空间的功能特性数据。 */
    suspend fun updateSpaceFeatureData(
        spaceId: Long,
        featureCode: String,
        request: SpaceFeatureDataUpdateRequest
    ): Result<SpaceFeatureData> = put(
        path = "/api/spaces/$spaceId/feature-data/$featureCode",
        request = request
    )

    /** 创建学习空间（参数形式）。 */
    suspend fun createSpace(
        userId: Long,
        name: String? = null,
        templateType: String? = null,
        goal: String? = null,
        targetDate: String? = null
    ): Result<SpaceItem> = createSpace(
        SpaceCreateRequest(
            userId = userId,
            name = name,
            templateType = templateType,
            goal = goal,
            examDate = targetDate
        )
    )

    /** 创建学习空间（请求体形式）。 */
    suspend fun createSpace(request: SpaceCreateRequest): Result<SpaceItem> =
        post("/api/spaces", request)

    /** 更新学习空间（参数形式）。 */
    suspend fun updateSpace(
        id: Long,
        userId: Long,
        name: String? = null,
        goal: String? = null,
        targetDate: String? = null
    ): Result<SpaceItem> = updateSpace(
        id = id,
        request = SpaceUpdateRequest(
            userId = userId,
            name = name,
            goal = goal,
            examDate = targetDate
        )
    )

    /** 更新学习空间（请求体形式）。 */
    suspend fun updateSpace(id: Long, request: SpaceUpdateRequest): Result<SpaceItem> =
        put("/api/spaces/$id", request)

    /** 删除学习空间。 */
    suspend fun deleteSpace(id: Long, userId: Long): Result<Unit> =
        delete("/api/spaces/$id?userId=$userId")

    /** 清除学习空间倒计时。 */
    suspend fun clearSpaceCountdown(id: Long, userId: Long): Result<SpaceItem> =
        deleteWithData("/api/spaces/$id/countdown?userId=$userId")

    /** 激活指定学习空间（切换当前空间）。 */
    suspend fun activateSpace(id: Long, userId: Long): Result<Unit> =
        post<SpaceActivateRequest, SpaceItem>(
            path = "/api/spaces/$id/activate",
            request = SpaceActivateRequest(userId = userId)
        ).fold(
            onSuccess = { Result.success(Unit) },
            onFailure = { error -> Result.failure(error) }
        )

    /** 发送 AI 助学团聊请求（非流式）。 */
    suspend fun assistantChat(request: AssistantChatRequest): Result<AssistantChatResult> =
        post("/api/assistant/chat", request)

    /** 获取用户 AI 助学团聊天历史。 */
    suspend fun getAssistantHistory(userId: Long): Result<List<AssistantHistoryItem>> =
        get("/api/assistant/history?userId=$userId")

    /** 获取用户错题本列表。 */
    suspend fun getWrongBook(userId: Long): Result<List<WrongBookItem>> =
        get("/api/wrongbook?userId=$userId")

    /** 获取用户知识点标签列表。 */
    suspend fun getKnowledgeTags(userId: Long): Result<List<String>> =
        get("/api/knowledge-tags?userId=$userId")

    /** 从照片判题结果中添加错题本条目。 */
    suspend fun addWrongBookFromPhoto(request: WrongBookAddRequest): Result<WrongBookItem> =
        post(
            path = "/api/wrongbook/photo/add",
            request = request,
            requestTimeoutMillis = WRONG_BOOK_ADD_TIMEOUT_MILLIS
        )

    /** 更新错题本条目。 */
    suspend fun updateWrongBookItem(itemId: Long, request: WrongBookUpdateRequest): Result<WrongBookItem> =
        patch(path = "/api/wrongbook/$itemId", request = request)

    /** 删除错题本条目。 */
    suspend fun deleteWrongBookItem(userId: Long, itemId: Long): Result<Unit> =
        delete(path = "/api/wrongbook/$itemId?userId=$userId")

    /** 获取用户的推荐练习题列表。 */
    suspend fun getRecommendations(userId: Long): Result<List<RecommendationItem>> =
        get("/api/recommendations?userId=$userId")

    /** 根据知识点标签生成推荐练习题。 */
    suspend fun generateRecommendations(request: RecommendationGenerateRequest): Result<List<RecommendationItem>> =
        post(
            path = "/api/recommendations/generate",
            request = request,
            requestTimeoutMillis = RECOMMENDATION_GENERATE_TIMEOUT_MILLIS
        )

    /** 删除推荐练习题。 */
    suspend fun deleteRecommendationItem(userId: Long, itemId: Long): Result<Unit> =
        delete(path = "/api/recommendations/$itemId?userId=$userId")

    /** 获取用户指定周的周计划。 */
    suspend fun getWeekPlans(userId: Long, weekStart: String): Result<WeekPlansResponse> =
        get("/api/plans/week?userId=$userId&weekStart=$weekStart")

    /** 创建学习计划项。 */
    suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem> =
        post(path = "/api/plans", request = request)

    /** 更新学习计划项。 */
    suspend fun patchPlan(planId: Long, request: PlanPatchRequest): Result<StudyPlanItem> =
        patch(path = "/api/plans/$planId", request = request)

    /** 删除学习计划项。 */
    suspend fun deletePlan(userId: Long, planId: Long): Result<DeletePlanResponse> =
        deleteWithData(path = "/api/plans/$planId?userId=$userId")

    /** 获取用户周报。 */
    suspend fun getWeeklyReport(userId: Long): Result<WeeklyReport> =
        get("/api/reports/weekly?userId=$userId")

    private suspend inline fun <reified Req : Any, reified Res : Any> post(
        path: String,
        request: Req,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.post(path) {
            contentType(ContentType.Application.Json)
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    private suspend inline fun <reified Req : Any, reified Res : Any> patch(
        path: String,
        request: Req,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.patch(path) {
            contentType(ContentType.Application.Json)
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    private suspend inline fun <reified Req : Any, reified Res : Any> put(
        path: String,
        request: Req,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.put(path) {
            contentType(ContentType.Application.Json)
            setBody(request)
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    private suspend fun delete(path: String, requestTimeoutMillis: Long? = null): Result<Unit> {
        return try {
            val envelope = client.delete(path) {
                applyTimeout(requestTimeoutMillis)
            }.body<ApiEnvelope<JsonElement>>()

            if (envelope.code != 0) {
                throw envelopeError(envelope)
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(IllegalStateException(mapErrorMessage(error), error))
        }
    }

    private suspend inline fun <reified Res : Any> deleteWithData(
        path: String,
        requestTimeoutMillis: Long? = null
    ): Result<Res> = requestWithData {
        client.delete(path) {
            applyTimeout(requestTimeoutMillis)
        }.body<ApiEnvelope<Res>>()
    }

    private suspend inline fun <reified Res : Any> get(path: String): Result<Res> {
        return requestWithData {
            client.get(path).body<ApiEnvelope<Res>>()
        }
    }

    private suspend fun streamPostEvents(
        path: String,
        request: Any,
        requestTimeoutMillis: Long? = null,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            var hasFrame = false
            client.preparePost(path) {
                contentType(ContentType.Application.Json)
                headers.append(HttpHeaders.Accept, "text/event-stream")
                setBody(request)
                applyTimeout(requestTimeoutMillis)
            }.execute { response ->
                if (!response.status.isSuccess()) {
                    throw IllegalStateException("流式接口返回异常（${response.status.value}）")
                }

                val channel = response.bodyAsChannel()
                var eventName: String? = null
                val dataLines = mutableListOf<String>()

                suspend fun emitFrame() {
                    if (dataLines.isEmpty() && eventName.isNullOrBlank()) return
                    val rawData = dataLines.joinToString("\n")
                    val event = SseEventParser.parse(
                        json = json,
                        eventName = eventName,
                        rawData = rawData
                    )
                    hasFrame = true
                    onEvent(event)
                    dataLines.clear()
                    eventName = null
                }

                while (!channel.isClosedForRead) {
                    val line = channel.readUTF8Line() ?: break
                    if (line.isBlank()) {
                        emitFrame()
                        continue
                    }
                    if (line.startsWith(":")) continue

                    when {
                        line.startsWith("event:") -> {
                            eventName = line.substringAfter("event:").trim()
                        }

                        line.startsWith("data:") -> {
                            dataLines += line.substringAfter("data:").trimStart()
                        }
                    }
                }
                emitFrame()
            }

            if (!hasFrame) {
                throw IllegalStateException("流式响应为空或格式不正确")
            }

            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(IllegalStateException(mapErrorMessage(error), error))
        }
    }

    private suspend fun postWithoutData(
        path: String,
        requestTimeoutMillis: Long? = null
    ): Result<Unit> {
        return try {
            val envelope = client.post(path) {
                applyTimeout(requestTimeoutMillis)
            }.body<ApiEnvelope<JsonElement>>()

            if (envelope.code != 0) {
                throw envelopeError(envelope)
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(IllegalStateException(mapErrorMessage(error), error))
        }
    }

    private suspend inline fun <reified Res : Any> requestWithData(
        block: suspend () -> ApiEnvelope<Res>
    ): Result<Res> {
        return try {
            val envelope = block()
            val data = envelope.data
                ?: throw envelopeError(envelope)
            if (envelope.code != 0) {
                throw envelopeError(envelope)
            }
            Result.success(data)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(IllegalStateException(mapErrorMessage(error), error))
        }
    }

    private fun envelopeError(envelope: ApiEnvelope<*>): IllegalStateException {
        return IllegalStateException(
            "${envelope.message} (code=${envelope.code}, requestId=${envelope.requestId})"
        )
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyTimeout(requestTimeoutMillis: Long?) {
        if (requestTimeoutMillis == null) return
        timeout {
            this.requestTimeoutMillis = requestTimeoutMillis
            this.socketTimeoutMillis = requestTimeoutMillis
        }
    }

    private fun mapErrorMessage(error: Throwable): String {
        return when (error) {
            is HttpRequestTimeoutException, is KtorSocketTimeoutException ->
                "请求超时，请稍后重试"

            is ClientRequestException ->
                "请求参数错误（${error.response.status.value}）"

            is ServerResponseException ->
                "服务暂时不可用（${error.response.status.value}）"

            is ResponseException ->
                "网络请求失败（${error.response.status.value}）"

            else -> error.message?.takeIf { it.isNotBlank() }
                ?: "网络请求失败，请检查网络或后端服务"
        }
    }

    /** 判断异常是否因"没有激活的学习空间"导致。 */
    fun isNoActiveSpaceError(error: Throwable?): Boolean {
        if (error == null) return false
        val message = buildString {
            append(error.message.orEmpty())
            append(' ')
            append(error.cause?.message.orEmpty())
        }
        return message.contains("NO_ACTIVE_SPACE", ignoreCase = true) ||
            message.contains("当前用户没有激活的学习空间") ||
            message.contains("code=4091", ignoreCase = true)
    }
}
