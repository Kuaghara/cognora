package org.example.front.network

import io.ktor.client.plugins.timeout
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.patch
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.encodeURLParameter
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import io.ktor.websocket.send
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonPrimitive
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi
import kotlin.random.Random
import org.example.front.core.auth.AuthenticatedApiClient
import org.example.front.core.network.AuthRequestOptions
import org.example.front.core.network.WebSocketPurpose
import org.example.front.core.network.SseEvent
import org.example.front.core.network.isNoActiveSpace
import org.example.front.core.network.requireApiData
import org.example.front.model.AssistantChatRequest
import org.example.front.model.AssistantChatResult
import org.example.front.model.AssistantConversationPage
import org.example.front.model.AssistantConversationSummary
import org.example.front.model.AssistantHistoryItem
import org.example.front.model.AssistantHistoryPage
import org.example.front.model.DeletePlanResponse
import org.example.front.model.DailyStat
import org.example.front.model.KnowledgeTagStat
import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.PhotoAnalyzeRequest
import org.example.front.model.PhotoAnalyzeResult
import org.example.front.model.PhotoJudgeRequest
import org.example.front.model.PhotoOcrResult
import org.example.front.model.ProfileUpdateRequest
import org.example.front.model.QuickReaderMessage
import org.example.front.model.ReadingSectionContent
import org.example.front.model.ReadingSectionSummary
import org.example.front.model.RecommendationGenerateRequest
import org.example.front.model.RecommendationItem
import org.example.front.model.ReciteArticleCreateRequest
import org.example.front.model.ReciteArticleItem
import org.example.front.model.ReciteArticleUpdateRequest
import org.example.front.model.ReciteAnalyzeRequest
import org.example.front.model.ReciteAnalyzeResult
import org.example.front.model.ReciteSuggestedAction
import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceCuratedContentItem
import org.example.front.model.SpaceCuratedContentPage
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
import org.example.front.model.WrongBookManualAddRequest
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
class EduApiClient(
    private val authenticated: AuthenticatedApiClient
) {

    private companion object {
        private const val PHOTO_ANALYZE_TIMEOUT_MILLIS = 70_000L
        private const val PHOTO_STREAM_TIMEOUT_MILLIS = 90_000L
        private const val RECITE_STREAM_TIMEOUT_MILLIS = 90_000L
        private const val RECITE_WS_AUDIO_CHUNK_BYTES = 32 * 1024
        private const val ASSISTANT_STREAM_TIMEOUT_MILLIS = 120_000L
        private const val WRONG_BOOK_ADD_TIMEOUT_MILLIS = 25_000L
        private const val RECOMMENDATION_GENERATE_TIMEOUT_MILLIS = 30_000L
    }

    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }
    private val backendUrls = authenticated.urls
    private val backendHttp get() = authenticated.httpClient
    private val idMaps = mutableMapOf<String, MutableMap<Long, String>>()
    private val assistantConversationIds = mutableMapOf<AssistantConversationKey, String>()
    private val planTasksByPlanId = mutableMapOf<String, List<BackendPlanTaskDTO>>()
    private val planMetaByPlanId = mutableMapOf<String, CachedPlanMeta>()
    private val planIdByTaskLegacy = mutableMapOf<Long, String>()
    private val taskPublicIdByLegacy = mutableMapOf<Long, String>()
    private val curatedContentPublicIds = mutableMapOf<Long, String>()

    /** 登出或切换账号时清空进程内 publicId / 会话 / 计划映射缓存。 */
    fun clearCaches() {
        idMaps.clear()
        assistantConversationIds.clear()
        planTasksByPlanId.clear()
        planMetaByPlanId.clear()
        planIdByTaskLegacy.clear()
        taskPublicIdByLegacy.clear()
        curatedContentPublicIds.clear()
    }

    /** 调用服务端 OCR（RapidOCR + 数学公式 ONNX）识别裁剪后的题目或解答图片。 */
    suspend fun recognizePhotoOcr(
        imageBase64: String,
        mimeType: String = "image/jpeg"
    ): Result<PhotoOcrResult> = backendRequest {
        val response = backendHttp.post(backendUrls.api("analyze/photo/ocr")) {
            contentType(ContentType.Application.Json)
            setBody(
                BackendPhotoOcrRequest(
                    imageBase64 = imageBase64,
                    mimeType = mimeType
                )
            )
            applyTimeout(PHOTO_ANALYZE_TIMEOUT_MILLIS)
        }.requireApiData<BackendPhotoOcrResponseDTO>()
        PhotoOcrResult(
            text = response.text,
            engine = response.engine,
            model = response.model,
            confidence = response.confidence,
            minConfidence = response.minConfidence,
            inferenceMs = response.inferenceMs
        )
    }

    /** 发送照片判题请求（非流式），返回结构化判题结果。 */
    suspend fun analyzePhoto(request: PhotoAnalyzeRequest): Result<PhotoAnalyzeResult> =
        backendRequest {
            val response = backendHttp.post(backendUrls.api("analyze/photo/question")) {
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", nextIdempotencyKey())
                setBody(
                    BackendPhotoQuestionRequest(
                        clientOcrText = request.questionText,
                        fileRef = "",
                        imageBase64 = request.imageBase64,
                        mimeType = request.mimeType.ifBlank {
                            if (request.imageBase64.isNotBlank()) "image/jpeg" else ""
                        }
                    )
                )
                applyTimeout(PHOTO_ANALYZE_TIMEOUT_MILLIS)
            }.requireApiData<BackendPhotoSolveDTO>()
            PhotoAnalyzeResult(
                isCorrect = null,
                score = null,
                errorType = "",
                explanation = response.solution.analysis,
                standardAnswer = response.solution.answer,
                analysis = response.solution.analysis,
                knowledgeTags = response.solution.knowledgeTags,
                mode = response.mode,
                problemRecordId = response.problemRecordId,
                judgeSessionId = response.judgeSessionId,
                resultSource = response.resultSource
            )
        }

    /** 提交手写答案并返回结构化判题结果。 */
    suspend fun analyzePhotoAnswer(request: PhotoJudgeRequest): Result<PhotoAnalyzeResult> =
        backendRequest {
            val response = backendHttp.post(backendUrls.api("analyze/photo/answer")) {
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", nextIdempotencyKey())
                setBody(
                    BackendPhotoAnswerRequest(
                        judgeSessionId = request.judgeSessionId,
                        clientOcrText = request.answerText,
                        fileRef = "",
                        imageBase64 = request.imageBase64,
                        mimeType = request.mimeType.ifBlank {
                            if (request.imageBase64.isNotBlank()) "image/jpeg" else ""
                        }
                    )
                )
                applyTimeout(PHOTO_ANALYZE_TIMEOUT_MILLIS)
            }.requireApiData<BackendPhotoJudgeDTO>()
            PhotoAnalyzeResult(
                isCorrect = response.isCorrect,
                score = response.score,
                errorType = response.errorType,
                explanation = response.explanation,
                analysis = response.analysis,
                knowledgeTags = response.knowledgeTags,
                mode = "JUDGE",
                problemRecordId = response.problemRecordId,
                judgeSessionId = response.judgeSessionId,
                resultSource = response.resultSource
            )
        }

    /** SSE 流式调用 AI 助学团聊，逐事件回调 onEvent。 */
    suspend fun streamAssistantChat(
        request: AssistantChatRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            val conversationId = ensureAssistantConversation(request.userId)
            val idempotencyKey = nextIdempotencyKey()
            val clientMessageId = nextIdempotencyKey()
            authenticated.sseClient.stream(
                "assistant/conversations/$conversationId/messages/stream"
            ) {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", idempotencyKey)
                setBody(
                    BackendAssistantMessageRequest(
                        content = request.message,
                        clientMessageId = clientMessageId
                    )
                )
            }.collect { event ->
                onEvent(event.toLegacyStreamEvent())
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    suspend fun streamAssistantApproval(
        userId: Long,
        runId: String,
        sequenceNo: Int,
        approved: Boolean,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            val conversationId = ensureAssistantConversation(userId)
            val idempotencyKey = nextIdempotencyKey()
            authenticated.sseClient.stream(
                "assistant/conversations/$conversationId/runs/$runId/approval"
            ) {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", idempotencyKey)
                setBody(
                    BackendAssistantApprovalRequest(
                        decision = if (approved) "APPROVE" else "REJECT",
                        sequenceNo = sequenceNo,
                        content = ""
                    )
                )
            }.collect { event ->
                onEvent(event.toLegacyStreamEvent())
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** 断线或切回前台时，通过 after_seq / Last-Event-ID 续连运行中的 Assistant Run SSE 流。 */
    suspend fun streamAssistantRun(
        runId: String,
        afterSeq: Long = 0L,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val normalized = runId.trim()
        if (normalized.isBlank()) {
            return Result.failure(IllegalArgumentException("runId 不能为空"))
        }
        val safeAfterSeq = afterSeq.coerceAtLeast(0L)
        return try {
            authenticated.sseClient.stream(
                "assistant/runs/$normalized/stream?after_seq=$safeAfterSeq",
                requestTimeoutMillis = ASSISTANT_STREAM_TIMEOUT_MILLIS
            ) {
                method = HttpMethod.Get
                headers.append("Last-Event-ID", safeAfterSeq.toString())
            }.collect { event ->
                onEvent(event.toLegacyStreamEvent())
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** 显式停止后台正在运行的 Assistant Run。 */
    suspend fun cancelAssistantRun(runId: String): Result<Unit> = backendUnit {
        val normalized = runId.trim()
        require(normalized.isNotBlank()) { "runId 不能为空" }
        backendHttp.post(backendUrls.api("assistant/runs/$normalized/cancel"))
            .requireApiData<JsonObject>()
    }

    /** 调用不落 Assistant 会话的一次性文本生成接口。 */
    suspend fun generateEphemeralAiText(
        scene: String,
        prompt: String,
        context: String
    ): Result<String> {
        return try {
            var streamed = ""
            var finalText = ""
            authenticated.sseClient.stream("ai/feature-text/stream") {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                setBody(
                    BackendFeatureTextRequest(
                        scene = scene,
                        prompt = prompt,
                        context = context
                    )
                )
                applyTimeout(ASSISTANT_STREAM_TIMEOUT_MILLIS)
            }.collect { event ->
                val payload = event.json as? JsonObject
                when (event.event) {
                    "delta" -> {
                        streamed += payload?.get("delta")?.jsonPrimitive?.contentOrNull.orEmpty()
                    }
                    "final" -> {
                        val result = payload?.get("result") as? JsonObject
                        finalText = result?.get("content")?.jsonPrimitive?.contentOrNull
                            ?: result?.get("text")?.jsonPrimitive?.contentOrNull
                            ?: streamed
                    }
                    "error", "cancelled" -> {
                        val message = payload?.get("message")?.jsonPrimitive?.contentOrNull
                            ?: "一次性 AI 生成失败"
                        throw IllegalStateException(message)
                    }
                }
            }
            val text = finalText.ifBlank { streamed }.trim()
            if (text.isBlank()) {
                Result.failure(IllegalStateException("一次性 AI 生成结果为空"))
            } else {
                Result.success(text)
            }
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** SSE 流式调用照片判题，逐事件回调 onEvent。 */
    suspend fun streamPhotoAnalyze(
        request: PhotoAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            authenticated.sseClient.stream("analyze/photo/question/stream") {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", nextIdempotencyKey())
                setBody(
                    BackendPhotoQuestionRequest(
                        clientOcrText = request.questionText,
                        fileRef = "",
                        imageBase64 = request.imageBase64,
                        mimeType = request.mimeType.ifBlank {
                            if (request.imageBase64.isNotBlank()) "image/jpeg" else ""
                        }
                    )
                )
            }.collect { event ->
                val legacy = event.toLegacyStreamEvent()
                if (event.event == "final") {
                    val payload = event.json as? JsonObject
                    val resultObject = (payload?.get("result") as? JsonObject) ?: payload
                    val dto = resultObject?.let {
                        json.decodeFromJsonElement<BackendPhotoSolveDTO>(it)
                    }
                    val result = dto?.let {
                        PhotoAnalyzeResult(
                            isCorrect = null,
                            score = null,
                            errorType = "",
                            explanation = it.solution.analysis,
                            standardAnswer = it.solution.answer,
                            analysis = it.solution.analysis,
                            knowledgeTags = it.solution.knowledgeTags,
                            mode = it.mode,
                            problemRecordId = it.problemRecordId,
                            judgeSessionId = it.judgeSessionId,
                            resultSource = it.resultSource
                        )
                    }
                    onEvent(
                        legacy.copy(
                            payload = result?.let { json.encodeToJsonElement(it) },
                            done = legacy.done
                        )
                    )
                } else {
                    onEvent(legacy)
                }
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** SSE 流式提交手写答案并判题。 */
    suspend fun streamPhotoJudge(
        request: PhotoJudgeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            authenticated.sseClient.stream("analyze/photo/answer/stream") {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", nextIdempotencyKey())
                setBody(
                    BackendPhotoAnswerRequest(
                        judgeSessionId = request.judgeSessionId,
                        clientOcrText = request.answerText,
                        fileRef = "",
                        imageBase64 = request.imageBase64,
                        mimeType = request.mimeType.ifBlank {
                            if (request.imageBase64.isNotBlank()) "image/jpeg" else ""
                        }
                    )
                )
            }.collect { event ->
                val legacy = event.toLegacyStreamEvent()
                if (event.event == "final") {
                    val payload = event.json as? JsonObject
                    val resultObject = (payload?.get("result") as? JsonObject) ?: payload
                    val dto = resultObject?.let {
                        json.decodeFromJsonElement<BackendPhotoJudgeDTO>(it)
                    }
                    val result = dto?.let {
                        PhotoAnalyzeResult(
                            isCorrect = it.isCorrect,
                            score = it.score,
                            errorType = it.errorType,
                            explanation = it.explanation,
                            analysis = it.analysis,
                            knowledgeTags = it.knowledgeTags,
                            mode = "JUDGE",
                            problemRecordId = it.problemRecordId,
                            judgeSessionId = it.judgeSessionId,
                            resultSource = it.resultSource
                        )
                    }
                    onEvent(
                        legacy.copy(
                            payload = result?.let { json.encodeToJsonElement(it) },
                            done = legacy.done
                        )
                    )
                } else {
                    onEvent(legacy)
                }
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** SSE 流式调用背诵评测，逐事件回调 onEvent。 */
    suspend fun streamReciteAnalyze(
        request: ReciteAnalyzeRequest,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val articleId = request.articleId
            ?: return Result.failure(IllegalArgumentException("recite article id is required"))
        var sessionId = ""
        return try {
            val articlePublicId = requirePublicId("recite", articleId)
            val session = backendHttp.post(
                backendUrls.api("recite/articles/$articlePublicId/checks")
            ).requireApiData<BackendReciteCheckSessionDTO>()
            sessionId = session.sessionId
            backendHttp.post(
                backendUrls.api("recite/checks/${session.sessionId}/transcript")
            ) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendReciteTranscriptRequest(
                        asrText = request.asrText,
                        asrConfidence = 0.90,
                        lowConfidenceWords = emptyList()
                    )
                )
            }.requireApiData<JsonElement>()
            val streamResult = streamReciteCheckResult(session.sessionId, onEvent)
            if (streamResult.isFailure) {
                cancelReciteCheckInternal(session.sessionId)
            }
            streamResult
        } catch (error: Throwable) {
            if (sessionId.isNotBlank()) cancelReciteCheckInternal(sessionId)
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /**
     * 背诵音频通过一次性票据认证的 WebSocket 上传；服务端 ASR 完成后，
     * 再通过 SSE 获取最终确定性结果。确认由用户显式触发，不在这里自动写入。
     */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun streamReciteAudioAnalyze(
        request: ReciteAnalyzeRequest,
        wavAudio: ByteArray,
        onPartial: suspend (String, Double) -> Unit,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val auth = authenticated
        val articleId = request.articleId
            ?: return Result.failure(IllegalArgumentException("recite article id is required"))
        if (wavAudio.isEmpty()) {
            return Result.failure(IllegalArgumentException("recite audio is empty"))
        }
        val sampleRateHz = wavIntLE(wavAudio, 24).takeIf { it > 0 } ?: 16_000
        val channels = wavShortLE(wavAudio, 22).takeIf { it > 0 } ?: 1
        var sessionId = ""
        return try {
            val articlePublicId = requirePublicId("recite", articleId)
            val session = backendHttp.post(
                backendUrls.api("recite/articles/$articlePublicId/checks")
            ).requireApiData<BackendReciteCheckSessionDTO>()
            sessionId = session.sessionId
            auth.webSocketConnector.connect(
                path = "analyze/recite/stream",
                purpose = WebSocketPurpose.RECITE,
                resourceId = session.sessionId
            ) {
                var ready = false
                while (true) {
                    val frame = incoming.receive()
                    val text = (frame as? Frame.Text)?.readText() ?: continue
                    val message = json.decodeFromString<BackendReciteWSMessage>(text)
                    when (message.type.lowercase()) {
                        "ready" -> {
                            if (ready) continue
                            ready = true
                            send(
                                Frame.Text(
                                    json.encodeToString(
                                        BackendReciteWSMessage(
                                            type = "start",
                                            mimeType = "audio/wav",
                                            sampleRateHz = sampleRateHz,
                                            channels = channels,
                                            language = "zh"
                                        )
                                    )
                                )
                            )
                            var offset = 0
                            while (offset < wavAudio.size) {
                                val end = minOf(offset + RECITE_WS_AUDIO_CHUNK_BYTES, wavAudio.size)
                                send(
                                    Frame.Text(
                                        json.encodeToString(
                                            BackendReciteWSMessage(
                                                type = "audio",
                                                data = Base64.encode(wavAudio.copyOfRange(offset, end))
                                            )
                                        )
                                    )
                                )
                                offset = end
                            }
                            send(Frame.Text(json.encodeToString(BackendReciteWSMessage(type = "finish"))))
                        }

                        "ping" -> send(
                            Frame.Text(json.encodeToString(BackendReciteWSMessage(type = "pong")))
                        )

                        "partial" -> onPartial(message.text, message.confidence)

                        "finished" -> {
                            if (!ready) error("recite WebSocket finished before ready")
                            return@connect
                        }

                        "error" -> error(
                            message.message.ifBlank {
                                message.errorCode.ifBlank { "recite audio upload failed" }
                            }
                        )
                    }
                }
            }
            val streamResult = streamReciteCheckResult(sessionId, onEvent)
            if (streamResult.isFailure) {
                cancelReciteCheckInternal(sessionId)
            }
            streamResult
        } catch (error: Throwable) {
            if (sessionId.isNotBlank()) cancelReciteCheckInternal(sessionId)
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** 实时边录边传背诵音频：录音开始即建立 WS 推送 16kHz PCM 分片并实时回调部分识别文本。 */
    @OptIn(ExperimentalEncodingApi::class)
    suspend fun streamReciteLiveAudio(
        request: ReciteAnalyzeRequest,
        audioChunks: kotlinx.coroutines.channels.ReceiveChannel<org.example.front.platform.ReciteAudioChunk>,
        onPartial: suspend (text: String, confidence: Double) -> Unit = { _, _ -> },
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val auth = authenticated
        val articleId = request.articleId
            ?: return Result.failure(IllegalArgumentException("recite article id is required"))
        var sessionId = ""
        return try {
            val articlePublicId = requirePublicId("recite", articleId)
            val session = backendHttp.post(
                backendUrls.api("recite/articles/$articlePublicId/checks")
            ).requireApiData<BackendReciteCheckSessionDTO>()
            sessionId = session.sessionId
            var uploadedBytes = 0
            auth.webSocketConnector.connect(
                path = "analyze/recite/stream",
                purpose = WebSocketPurpose.RECITE,
                resourceId = session.sessionId
            ) {
                var ready = false
                var senderJob: kotlinx.coroutines.Job? = null
                try {
                    while (true) {
                        val frame = kotlinx.coroutines.withTimeout(45_000L) {
                            incoming.receive()
                        }
                        val text = (frame as? Frame.Text)?.readText() ?: continue
                        val message = json.decodeFromString<BackendReciteWSMessage>(text)
                        when (message.type.lowercase()) {
                            "ready" -> {
                                if (ready) continue
                                ready = true
                                send(
                                    Frame.Text(
                                        json.encodeToString(
                                            BackendReciteWSMessage(
                                                type = "start",
                                                mimeType = "audio/pcm",
                                                sampleRateHz = 16_000,
                                                channels = 1,
                                                language = "zh"
                                            )
                                        )
                                    )
                                )
                                senderJob = launch {
                                    for (chunk in audioChunks) {
                                        if (chunk.pcm16.isEmpty()) continue
                                        uploadedBytes += chunk.pcm16.size
                                        send(
                                            Frame.Text(
                                                json.encodeToString(
                                                    BackendReciteWSMessage(
                                                        type = "audio",
                                                        data = Base64.encode(chunk.pcm16)
                                                    )
                                                )
                                            )
                                        )
                                    }
                                    if (uploadedBytes > 0) {
                                        send(
                                            Frame.Text(
                                                json.encodeToString(BackendReciteWSMessage(type = "finish"))
                                            )
                                        )
                                    }
                                }
                            }

                            "ping" -> send(
                                Frame.Text(json.encodeToString(BackendReciteWSMessage(type = "pong")))
                            )

                            "partial" -> onPartial(message.text, message.confidence)

                            "finished" -> {
                                if (!ready) error("recite WebSocket finished before ready")
                                return@connect
                            }

                            "error" -> error(
                                message.message.ifBlank {
                                    message.errorCode.ifBlank { "recite live audio upload failed" }
                                }
                            )
                        }
                    }
                } finally {
                    senderJob?.cancel()
                }
            }
            if (uploadedBytes <= 0) {
                cancelReciteCheckInternal(sessionId)
                return Result.failure(IllegalStateException("未采集到有效音频，请重录。"))
            }
            val streamResult = streamReciteCheckResult(sessionId, onEvent)
            if (streamResult.isFailure) {
                cancelReciteCheckInternal(sessionId)
            }
            streamResult
        } catch (error: Throwable) {
            if (sessionId.isNotBlank()) cancelReciteCheckInternal(sessionId)
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    suspend fun confirmReciteCheck(
        sessionId: String,
        confirmed: Boolean = true,
        idempotencyKey: String? = null
    ): Result<Unit> = backendRequest {
        val trimmedSessionId = sessionId.trim()
        val resolvedIdempotencyKey = idempotencyKey?.trim()?.takeIf { it.isNotBlank() }
            ?: trimmedSessionId.takeIf { it.isNotBlank() }?.let { "recite-confirm-$it" }
            ?: nextIdempotencyKey()
        backendHttp.post(
            backendUrls.api("recite/checks/$trimmedSessionId/confirm")
        ) {
            contentType(ContentType.Application.Json)
            headers.append("Idempotency-Key", resolvedIdempotencyKey)
            setBody(
                BackendReciteConfirmRequest(
                    idempotencyKey = resolvedIdempotencyKey,
                    confirmed = confirmed
                )
            )
        }.requireApiData<JsonElement>().let { }
    }

    suspend fun cancelReciteCheck(sessionId: String): Result<Unit> = backendRequest {
        backendHttp.post(
            backendUrls.api("recite/checks/${sessionId.trim()}/cancel")
        ).requireApiData<JsonElement>().let { }
    }

    private suspend fun streamReciteCheckResult(
        sessionId: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            authenticated.sseClient.stream(
                "analyze/recite/$sessionId/result/stream",
                requestTimeoutMillis = RECITE_STREAM_TIMEOUT_MILLIS
            ) {
                method = HttpMethod.Post
            }.collect { event ->
                val legacy = event.toLegacyStreamEvent()
                if (event.event == "final") {
                    val payload = event.json as? JsonObject
                    val resultObject = (payload?.get("result") as? JsonObject) ?: payload
                    val finalResult = resultObject?.let {
                        json.decodeFromJsonElement<BackendReciteCheckResultDTO>(it)
                    }
                    onEvent(
                        legacy.copy(
                            payload = finalResult?.let {
                                json.encodeToJsonElement(toReciteAnalyzeResult(it))
                            }
                        )
                    )
                } else {
                    onEvent(legacy)
                }
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    private suspend fun cancelReciteCheckInternal(sessionId: String) {
        runCatching { cancelReciteCheck(sessionId) }
    }

    private fun wavIntLE(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 4 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)
    }

    private fun wavShortLE(bytes: ByteArray, offset: Int): Int {
        if (offset < 0 || offset + 2 > bytes.size) return 0
        return (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8)
    }

    private fun toReciteAnalyzeResult(dto: BackendReciteCheckResultDTO): ReciteAnalyzeResult {
        return ReciteAnalyzeResult(
            sessionId = dto.sessionId,
            articleTitle = dto.articleTitle,
            targetText = dto.targetText,
            recognizedText = dto.asrText,
            accuracy = dto.accuracy,
            missingWords = dto.missingWords,
            wrongWords = dto.wrongWords,
            lowConfidenceWords = dto.lowConfidenceWords,
            suggestion = dto.suggestion,
            lowAccuracy = dto.lowAccuracy,
            comparisonVersion = dto.comparisonVersion,
            suggestionSource = dto.suggestionSource,
            suggestedActions = dto.suggestedActions.map {
                ReciteSuggestedAction(type = it.type, label = it.label)
            }
        )
    }

    /** 获取用户的背诵文章列表。 */
    suspend fun getReciteArticles(userId: Long): Result<List<ReciteArticleItem>> =
        backendRequest {
            val page = backendHttp.get(backendUrls.api("recite/articles"))
                .requireApiData<BackendReciteArticlePageDTO>()
            page.items.map(::toReciteArticleItem)
        }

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
        backendRequest {
            toReciteArticleItem(
                backendHttp.post(backendUrls.api("recite/articles")) {
                    contentType(ContentType.Application.Json)
                    setBody(
                        BackendReciteArticleCreateRequest(
                            title = request.title,
                            content = request.content
                        )
                    )
                }.requireApiData<BackendReciteArticleDTO>()
            )
        }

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
    suspend fun updateReciteArticle(
        articleId: Long,
        request: ReciteArticleUpdateRequest
    ): Result<ReciteArticleItem> = backendRequest {
        toReciteArticleItem(
            backendHttp.put(
                backendUrls.api("recite/articles/${requirePublicId("recite", articleId)}")
            ) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendReciteArticleUpdateRequest(
                        title = request.title,
                        content = request.content
                    )
                )
            }.requireApiData<BackendReciteArticleDTO>()
        )
    }

    /** 删除背诵文章。 */
    suspend fun deleteReciteArticle(articleId: Long, userId: Long): Result<Unit> =
        backendUnit {
            backendHttp.delete(
                backendUrls.api("recite/articles/${requirePublicId("recite", articleId)}")
            ).requireApiData<JsonElement>()
        }

    /** 更新用户资料。 */
    suspend fun updateProfile(request: ProfileUpdateRequest): Result<UserProfile> =
        backendRequest {
            val dto = backendHttp.patch(backendUrls.api("auth/profile")) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendProfileUpdateRequest(
                        username = request.username,
                        displayName = request.displayName,
                        avatarKey = request.avatarKey,
                        currentPassword = request.currentPassword,
                        newPassword = request.newPassword
                    )
                )
            }.requireApiData<BackendProfileDTO>()
            UserProfile(
                userId = stablePublicId(dto.publicId),
                publicId = dto.publicId,
                username = dto.username,
                displayName = dto.displayName,
                avatarKey = dto.avatarKey,
                grade = dto.grade
            )
        }

    /** 获取用户的所有学习空间列表。 */
    suspend fun getSpaces(userId: Long): Result<List<SpaceItem>> = backendRequest {
        val items = backendHttp.get(backendUrls.api("spaces"))
            .requireApiData<List<BackendSpaceDTO>>()
        items.map(::toSpaceItem)
    }

    /** 获取用户当前激活的学习空间。 */
    suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> = backendRequest {
        toSpaceItem(
            backendHttp.get(backendUrls.api("spaces/current"))
                .requireApiData<BackendSpaceDTO>()
        )
    }

    /** 获取学习空间模板列表。 */
    suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>> = backendRequest {
        backendHttp.get(backendUrls.api("spaces/templates"))
            .requireApiData<List<BackendSpaceTemplateDTO>>()
            .map { item ->
                SpaceTemplateOption(
                    code = item.templateType,
                    label = item.name,
                    defaultSpaceName = item.defaultName,
                    description = item.category,
                    isPreset = true
                )
            }
    }

    /** 获取指定空间的助教人设信息。 */
    suspend fun getSpaceAssistantPersona(spaceId: Long, userId: Long): Result<SpaceAssistantPersona> =
        backendRequest {
            val dto = backendHttp.get(
                backendUrls.api("spaces/${requirePublicId("space", spaceId)}/assistant-persona")
            ).requireApiData<BackendAssistantPersonaDTO>()
            SpaceAssistantPersona(
                id = spaceId,
                spaceId = spaceId,
                assistantName = dto.assistantName,
                assistantAvatarKey = dto.avatarKey,
                assistantBio = dto.bio,
                updatedAt = dto.updatedAt
            )
        }

    /** 更新指定空间的助教人设信息。 */
    suspend fun updateSpaceAssistantPersona(
        spaceId: Long,
        request: SpaceAssistantPersonaUpdateRequest
    ): Result<SpaceAssistantPersona> = backendRequest {
        val dto = backendHttp.put(
            backendUrls.api("spaces/${requirePublicId("space", spaceId)}/assistant-persona")
        ) {
            contentType(ContentType.Application.Json)
            setBody(
                BackendAssistantPersonaUpdateRequest(
                    assistantName = request.assistantName,
                    avatarKey = request.assistantAvatarKey,
                    bio = request.assistantBio
                )
            )
        }.requireApiData<BackendAssistantPersonaDTO>()
        SpaceAssistantPersona(
            id = spaceId,
            spaceId = spaceId,
            assistantName = dto.assistantName,
            assistantAvatarKey = dto.avatarKey,
            assistantBio = dto.bio,
            updatedAt = dto.updatedAt
        )
    }

    /** 获取指定空间的精选资料列表。 */
    suspend fun getSpaceCuratedContent(
        spaceId: Long,
        userId: Long,
        page: Int = 1,
        size: Int = 20,
        sectionIndex: Int = 0,
    ): Result<SpaceCuratedContentPage> = backendRequest {
        val http = backendHttp
        val normalizedPage = page.coerceAtLeast(1)
        val normalizedSize = size.coerceIn(1, 100)
        val normalizedSection = sectionIndex.coerceAtLeast(0)
        val materialPage = http.get(
            backendUrls.api(
                "reading/materials?page=$normalizedPage&size=$normalizedSize"
            )
        ).requireApiData<BackendReadingMaterialPageDTO>()
        val result = coroutineScope {
            materialPage.items.mapIndexed { index, item ->
                async {
                    val content = http.get(
                        backendUrls.api(
                            "reading/materials/${item.id}/content?sectionIndex=$normalizedSection"
                        )
                    ).requireApiData<BackendReadingContentDTO>()
                    val legacyId = stablePublicId(item.id)
                    Triple(legacyId, item.id, SpaceCuratedContentItem(
                        id = legacyId,
                        spaceId = spaceId,
                        category = "官方资料",
                        title = item.title,
                        summary = item.summary,
                        content = content.current.text,
                        sortOrder = (normalizedPage - 1) * normalizedSize + index,
                        updatedAt = item.updatedAt,
                        anchor = content.current.anchor,
                        sectionIndex = content.current.index,
                        sectionTitle = content.current.title.takeIf { it.isNotBlank() },
                        pageNo = content.current.pageNo,
                        previousSection = content.previous?.toReadingSectionSummary(),
                        nextSection = content.next?.toReadingSectionSummary(),
                        progressPercent = maxOf(content.progress, item.progressPercent)
                    ))
                }
            }.awaitAll()
        }.map { (legacyId, publicId, curatedItem) ->
            curatedContentPublicIds[legacyId] = publicId
            curatedItem
        }
        SpaceCuratedContentPage(
            items = result,
            page = materialPage.page,
            size = materialPage.size,
            total = materialPage.total,
            hasNext = materialPage.hasNext
        )
    }

    /** 按章节下标读取单篇资料正文及前后邻接章节元数据。 */
    suspend fun getReadingMaterialContent(
        materialId: Long,
        sectionIndex: Int = 0,
    ): Result<ReadingSectionContent> = backendRequest {
        val backendMaterialId = curatedContentPublicIds[materialId]
            ?: error("阅读资料尚未加载")
        val normalizedSection = sectionIndex.coerceAtLeast(0)
        val content = backendHttp.get(
            backendUrls.api(
                "reading/materials/$backendMaterialId/content?sectionIndex=$normalizedSection"
            )
        ).requireApiData<BackendReadingContentDTO>()
        ReadingSectionContent(
            materialId = materialId,
            title = content.material.title,
            summary = content.material.summary,
            sectionIndex = content.current.index,
            pageNo = content.current.pageNo,
            sectionTitle = content.current.title,
            text = content.current.text,
            anchor = content.current.anchor,
            previousSection = content.previous?.toReadingSectionSummary(),
            nextSection = content.next?.toReadingSectionSummary(),
            progressPercent = maxOf(content.progress, content.material.progressPercent)
        )
    }
    suspend fun saveReadingProgress(
        materialId: Long,
        anchor: String,
        percent: Double
    ): Result<Unit> = backendRequest {
        val backendMaterialId = curatedContentPublicIds[materialId]
            ?: error("阅读资料尚未加载")
        backendHttp.put(
            backendUrls.api("reading/materials/$backendMaterialId/progress")
        ) {
            contentType(ContentType.Application.Json)
            setBody(
                BackendReadingProgressRequest(
                    anchor = anchor,
                    percent = percent.coerceIn(0.0, 100.0)
                )
            )
        }.requireApiData<BackendReadingMaterialDTO>()
        Unit
    }

    /**
     * 无状态阅读器快捷 AI：追问直接携带浮窗本地 messages 历史，不创建服务端会话。
     */
    suspend fun streamQuickReaderChat(
        materialId: Long,
        selectedText: String,
        anchor: String,
        question: String,
        action: String = "EXPLAIN",
        messages: List<QuickReaderMessage> = emptyList(),
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        val backendMaterialId = curatedContentPublicIds[materialId]
            ?: return Result.failure(IllegalStateException("阅读资料尚未加载"))
        val sanitizedMessages = messages
            .mapNotNull { msg ->
                val role = msg.role.trim().lowercase()
                val content = msg.content.trim().take(4_000)
                if ((role == "user" || role == "assistant") && content.isNotBlank()) {
                    QuickReaderMessage(role = role, content = content)
                } else {
                    null
                }
            }
            .takeLast(20)
        return try {
            authenticated.sseClient.stream(
                "reading/materials/$backendMaterialId/quick-ai/stream",
                requestTimeoutMillis = ASSISTANT_STREAM_TIMEOUT_MILLIS
            ) {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                setBody(
                    BackendQuickReaderRequest(
                        selectedText = selectedText,
                        anchor = anchor,
                        action = action,
                        question = question,
                        messages = sanitizedMessages
                    )
                )
            }.collect { onEvent(it.toLegacyStreamEvent()) }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    /** 获取指定空间的工作区配置。 */
    suspend fun getSpaceWorkspaceConfig(spaceId: Long, userId: Long): Result<SpaceWorkspaceConfig> =
        backendRequest {
            val dto = backendHttp.get(
                backendUrls.api("spaces/${requirePublicId("space", spaceId)}/workspace-config")
            ).requireApiData<BackendWorkspaceConfigDTO>()
            SpaceWorkspaceConfig(
                spaceId = spaceId,
                secondaryFeatures = dto.secondaryFeatures
            )
        }

    /** 更新指定空间的工作区配置。 */
    suspend fun updateSpaceWorkspaceConfig(
        spaceId: Long,
        request: SpaceWorkspaceConfigUpdateRequest
    ): Result<SpaceWorkspaceConfig> = backendRequest {
        val dto = backendHttp.put(
            backendUrls.api("spaces/${requirePublicId("space", spaceId)}/workspace-config")
        ) {
            contentType(ContentType.Application.Json)
            setBody(BackendWorkspaceConfigUpdateRequest(request.secondaryFeatures))
        }.requireApiData<BackendWorkspaceConfigDTO>()
        SpaceWorkspaceConfig(
            spaceId = spaceId,
            secondaryFeatures = dto.secondaryFeatures
        )
    }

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
        backendRequest {
            val created = toSpaceItem(
                backendHttp.post(backendUrls.api("spaces")) {
                    contentType(ContentType.Application.Json)
                    setBody(
                        BackendCreateSpaceRequest(
                            name = request.name.orEmpty(),
                            description = "",
                            goal = request.goal.orEmpty(),
                            templateType = request.templateType.orEmpty(),
                            targetDate = request.examDate
                        )
                    )
                }.requireApiData<BackendSpaceDTO>()
            )
            assistantConversationIds.clear()
            created
        }

    /** 更新学习空间（参数形式）。 */
    suspend fun updateSpace(
        id: Long,
        userId: Long,
        name: String? = null,
        goal: String? = null,
        targetDate: String? = null,
        clearTargetDate: Boolean = false
    ): Result<SpaceItem> = updateSpace(
        id = id,
        request = SpaceUpdateRequest(
            userId = userId,
            name = name,
            goal = goal,
            examDate = targetDate
        ),
        clearTargetDate = clearTargetDate
    )

    /** 更新学习空间（请求体形式）。 */
    suspend fun updateSpace(
        id: Long,
        request: SpaceUpdateRequest,
        clearTargetDate: Boolean = false
    ): Result<SpaceItem> =
        backendRequest {
            toSpaceItem(
                backendHttp.put(
                    backendUrls.api("spaces/${requirePublicId("space", id)}")
                ) {
                    contentType(ContentType.Application.Json)
                    setBody(
                        BackendUpdateSpaceRequest(
                            name = request.name,
                            description = null,
                            goal = request.goal,
                            templateType = null,
                            targetDate = request.examDate,
                            clearTargetDate = clearTargetDate
                        )
                    )
                }.requireApiData<BackendSpaceDTO>()
            )
        }

    /** 删除学习空间。 */
    suspend fun deleteSpace(id: Long, userId: Long): Result<Unit> =
        backendUnit {
            backendHttp.delete(
                backendUrls.api("spaces/${requirePublicId("space", id)}")
            ).requireApiData<JsonElement>()
        }

    /** 清除学习空间倒计时。 */
    suspend fun clearSpaceCountdown(id: Long, userId: Long): Result<SpaceItem> =
        backendRequest {
            toSpaceItem(
                backendHttp.delete(
                    backendUrls.api("spaces/${requirePublicId("space", id)}/countdown")
                ).requireApiData<BackendSpaceDTO>()
            )
        }

    /** 激活指定学习空间（切换当前空间）。 */
    suspend fun activateSpace(id: Long, userId: Long): Result<Unit> =
        backendRequest {
            toSpaceItem(
                backendHttp.post(
                    backendUrls.api("spaces/${requirePublicId("space", id)}/activate")
                ).requireApiData<BackendSpaceDTO>()
            )
            assistantConversationIds.clear()
            Unit
        }

    /** 发送 AI 助学团聊请求（非流式）。 */
    suspend fun assistantChat(request: AssistantChatRequest): Result<AssistantChatResult> {
        val text = StringBuilder()
        val result = streamAssistantChat(request) { event ->
            event.delta?.let(text::append)
            event.payload?.let { payload ->
                payload.stringField("content")?.let { content ->
                    if (content.length > text.length) {
                        text.clear()
                        text.append(content)
                    }
                }
            }
        }
        return result.map {
            AssistantChatResult(reply = text.toString())
        }
    }

    /** 获取用户 AI 助学团聊天历史。 */
    suspend fun getAssistantHistory(userId: Long): Result<List<AssistantHistoryItem>> {
        return backendRequest {
            val cacheKey = currentAssistantConversationKey(userId)
            val conversationId = assistantConversationIdFor(cacheKey) ?: run {
                val page = backendHttp.get(
                    backendUrls.api("assistant/conversations?limit=1")
                ).requireApiData<BackendConversationPageDTO>()
                page.items.firstOrNull()?.id ?: return@backendRequest emptyList()
            }
            assistantConversationIds[cacheKey] = conversationId
            backendHttp.get(
                backendUrls.api("assistant/conversations/$conversationId/messages?limit=50")
            ).requireApiData<BackendMessagePageDTO>()
                .items
                .reversed()
                .map { AssistantHistoryItem(role = it.role, content = it.content) }
        }
    }

    suspend fun listAssistantConversations(
        userId: Long,
        cursor: String? = null,
        limit: Int = 20
    ): Result<AssistantConversationPage> {
        return backendRequest {
            val query = buildString {
                append("assistant/conversations?limit=${limit.coerceIn(1, 50)}")
                cursor?.takeIf { it.isNotBlank() }?.let {
                    append("&cursor=")
                    append(it)
                }
            }
            val page = backendHttp.get(backendUrls.api(query))
                .requireApiData<BackendConversationPageDTO>()
            AssistantConversationPage(
                items = page.items.map {
                    AssistantConversationSummary(
                        id = it.id,
                        title = it.title.ifBlank { "未命名对话" },
                        state = it.state,
                        activeRunId = it.activeRunId,
                        lastMessageAt = it.lastMessageAt.ifBlank { null }
                    )
                },
                nextCursor = page.nextCursor.ifBlank { null },
                hasNext = page.hasNext
            )
        }
    }

    suspend fun getAssistantConversationHistory(
        userId: Long,
        conversationId: String,
        before: String? = null,
        limit: Int = 20
    ): Result<AssistantHistoryPage> {
        return backendRequest {
            val cacheKey = currentAssistantConversationKey(userId)
            assistantConversationIds[cacheKey] = conversationId
            val query = buildString {
                append("assistant/conversations/")
                append(conversationId)
                append("/messages?limit=")
                append(limit.coerceIn(1, 100))
                before?.takeIf { it.isNotBlank() }?.let {
                    append("&before=")
                    append(it.encodeURLParameter())
                }
            }
            val page = backendHttp.get(backendUrls.api(query))
                .requireApiData<BackendMessagePageDTO>()
            AssistantHistoryPage(
                items = page.items
                    .reversed()
                    .map { AssistantHistoryItem(role = it.role, content = it.content) },
                nextCursor = page.nextCursor.ifBlank { null },
                hasNext = page.hasNext
            )
        }
    }

    suspend fun createAssistantConversation(
        userId: Long,
        title: String
    ): Result<AssistantConversationSummary> {
        return backendRequest {
            val cacheKey = currentAssistantConversationKey(userId)
            val dto = backendHttp.post(backendUrls.api("assistant/conversations")) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendCreateConversationRequest(
                        spaceId = cacheKey.spacePublicId,
                        title = title.trim().ifBlank { "新对话" }
                    )
                )
            }.requireApiData<BackendConversationDTO>()
            assistantConversationIds[cacheKey] = dto.id
            AssistantConversationSummary(
                id = dto.id,
                title = dto.title.ifBlank { "新对话" },
                state = dto.state,
                activeRunId = dto.activeRunId,
                lastMessageAt = dto.lastMessageAt.ifBlank { null }
            )
        }
    }

    suspend fun getAssistantConversation(
        conversationId: String
    ): Result<AssistantConversationSummary> = backendRequest {
        val dto = backendHttp.get(backendUrls.api("assistant/conversations/$conversationId"))
            .requireApiData<BackendConversationDTO>()
        val pending = dto.pendingApproval
            ?.takeIf { it.runId.isNotBlank() && it.sequenceNo > 0 }
            ?.let { approval ->
                org.example.front.model.AssistantPendingApproval(
                    runId = approval.runId,
                    sequenceNo = approval.sequenceNo,
                    toolName = approval.toolName,
                    prompt = approval.prompt,
                    preview = approval.preview?.let { element ->
                        if (element is kotlinx.serialization.json.JsonPrimitive && element.isString) {
                            element.content
                        } else {
                            element.toString()
                        }
                    }.orEmpty(),
                    expiresAt = approval.expiresAt.ifBlank { null },
                    actions = approval.actions.ifEmpty { listOf("APPROVE", "REJECT") }
                )
            }
        AssistantConversationSummary(
            id = dto.id,
            title = dto.title.ifBlank { "未命名对话" },
            state = dto.state,
            activeRunId = dto.activeRunId,
            lastMessageAt = dto.lastMessageAt.ifBlank { null },
            pendingApproval = pending,
            pendingInputPrompt = dto.pendingInputPrompt.ifBlank { null },
            pendingInputExpiresAt = dto.pendingInputExpiresAt.ifBlank { null }
        )
    }

    suspend fun renameAssistantConversation(
        conversationId: String,
        title: String
    ): Result<Unit> = backendUnit {
        backendHttp.patch(backendUrls.api("assistant/conversations/$conversationId")) {
            contentType(ContentType.Application.Json)
            setBody(BackendRenameConversationRequest(title = title.trim()))
        }.requireApiData<BackendConversationDTO>()
    }

    suspend fun deleteAssistantConversation(conversationId: String): Result<Unit> = backendUnit {
        backendHttp.delete(backendUrls.api("assistant/conversations/$conversationId"))
            .requireApiData<JsonObject>()
        assistantConversationIds.entries.removeAll { it.value == conversationId }
    }

    /** 获取用户错题本列表。 */
    suspend fun getWrongBook(userId: Long): Result<List<WrongBookItem>> = backendRequest {
        val page = backendHttp.get(backendUrls.api("wrongbook"))
            .requireApiData<BackendWrongBookPageDTO>()
        page.items.map(::toWrongBookItem)
    }

    /** 获取用户知识点标签列表。 */
    suspend fun getKnowledgeTags(userId: Long): Result<List<String>> = backendRequest {
        backendHttp.get(backendUrls.api("knowledge-tags"))
            .requireApiData<BackendKnowledgeTagPageDTO>()
            .items
            .map { it.knowledgeTag }
    }

    /** 从照片判题结果中添加错题本条目。 */
    suspend fun addWrongBookFromPhoto(request: WrongBookAddRequest): Result<WrongBookItem> =
        backendRequest {
            val resolvedSourceRecordId = request.sourceRecordPublicId
                ?.trim()
                ?.takeIf { it.isNotBlank() }
                ?: request.sourceRecordId?.toString().orEmpty()
            toWrongBookItem(
                backendHttp.post(backendUrls.api("wrongbook/photo/add")) {
                    contentType(ContentType.Application.Json)
                    setBody(
                        BackendWrongBookAddRequest(
                            itemId = resolvedSourceRecordId.ifBlank {
                                stablePublicId(request.questionTextRaw).toString()
                            },
                            knowledgeTag = request.knowledgeTag.orEmpty(),
                            sourceRecordId = resolvedSourceRecordId,
                            questionText = request.questionTextRaw,
                            wrongAnswer = request.wrongAnswerRaw,
                            correctAnswer = request.correctAnswerRaw,
                            note = "",
                            priority = request.priority
                        )
                    )
                }.requireApiData<BackendWrongBookItemDTO>()
            )
        }

    /** 从背诵评测结果中添加错题本条目。 */
    suspend fun addWrongBookFromRecite(
        request: WrongBookManualAddRequest,
        sourceRecordId: String,
        idempotencyKey: String
    ): Result<WrongBookItem> = backendRequest {
        val normalizedKey = idempotencyKey.trim()
        require(normalizedKey.isNotBlank()) { "Idempotency-Key 不能为空" }
        val resolvedSource = sourceRecordId.trim().ifBlank {
            stablePublicId(request.questionText).toString()
        }
        toWrongBookItem(
            backendHttp.post(backendUrls.api("wrongbook/recite/add")) {
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", normalizedKey)
                setBody(
                    BackendWrongBookAddRequest(
                        itemId = resolvedSource,
                        knowledgeTag = request.knowledgeTag,
                        sourceRecordId = resolvedSource,
                        questionText = request.questionText,
                        wrongAnswer = request.wrongAnswer,
                        correctAnswer = request.correctAnswer,
                        note = "",
                        priority = request.priority
                    )
                )
                applyTimeout(WRONG_BOOK_ADD_TIMEOUT_MILLIS)
            }.requireApiData<BackendWrongBookItemDTO>()
        )
    }

    /** 手工新增错题；同一逻辑提交必须复用同一个 Idempotency-Key。 */
    suspend fun addWrongBookManual(
        request: WrongBookManualAddRequest,
        idempotencyKey: String
    ): Result<WrongBookItem> = backendRequest {
        val normalizedKey = idempotencyKey.trim()
        require(normalizedKey.isNotBlank()) { "Idempotency-Key 不能为空" }
        toWrongBookItem(
            backendHttp.post(backendUrls.api("wrongbook")) {
                contentType(ContentType.Application.Json)
                headers.append("Idempotency-Key", normalizedKey)
                setBody(
                    BackendWrongBookManualAddRequest(
                        questionText = request.questionText,
                        wrongAnswer = request.wrongAnswer,
                        correctAnswer = request.correctAnswer,
                        knowledgeTag = request.knowledgeTag,
                        priority = request.priority,
                    )
                )
                applyTimeout(WRONG_BOOK_ADD_TIMEOUT_MILLIS)
            }.requireApiData<BackendWrongBookItemDTO>()
        )
    }

    /** 更新错题本条目。 */
    suspend fun updateWrongBookItem(
        itemId: Long,
        request: WrongBookUpdateRequest
    ): Result<WrongBookItem> = backendRequest {
        toWrongBookItem(
            backendHttp.patch(
                backendUrls.api("wrongbook/${requirePublicId("wrongbook", itemId)}")
            ) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendWrongBookUpdateRequest(
                        knowledgeTag = request.knowledgeTag,
                        priority = request.priority,
                        note = request.note
                    )
                )
            }.requireApiData<BackendWrongBookItemDTO>()
        )
    }

    /** 删除错题本条目。 */
    suspend fun deleteWrongBookItem(userId: Long, itemId: Long): Result<Unit> =
        backendUnit {
            backendHttp.delete(
                backendUrls.api("wrongbook/${requirePublicId("wrongbook", itemId)}")
            ).requireApiData<JsonElement>()
        }

    suspend fun cleanupWrongBookText(
        rawText: String,
        sourceRecordId: String,
        textKind: String = "QUESTION"
    ): Result<String> = backendRequest {
        val response = backendHttp.post(backendUrls.api("wrongbook/cleanup")) {
            contentType(ContentType.Application.Json)
            setBody(
                BackendWrongBookCleanupRequest(
                    rawText = rawText,
                    sourceRecordId = sourceRecordId,
                    textKind = textKind
                )
            )
        }.requireApiData<BackendWrongBookCleanupResponse>()
        if (response.autoApplied && response.correctedText.isNotBlank()) {
            response.correctedText
        } else {
            rawText
        }
    }

    /** 获取用户的推荐练习题列表。 */
    suspend fun getRecommendations(userId: Long): Result<List<RecommendationItem>> = backendRequest {
        backendHttp.get(backendUrls.api("recommendations"))
            .requireApiData<BackendRecommendationPageDTO>()
            .items
            .map(::toRecommendationItem)
    }

    /** 根据知识点标签生成推荐练习题；同一逻辑操作必须复用同一个 Idempotency-Key。 */
    suspend fun generateRecommendations(
        request: RecommendationGenerateRequest,
        idempotencyKey: String = nextIdempotencyKey()
    ): Result<List<RecommendationItem>> = backendRequest {
        val normalizedKey = idempotencyKey.trim()
        require(normalizedKey.isNotBlank()) { "Idempotency-Key 不能为空" }
        val response = backendHttp.post(backendUrls.api("recommendations/generate")) {
            contentType(ContentType.Application.Json)
            headers.append("Idempotency-Key", normalizedKey)
            setBody(
                BackendRecommendationGenerateRequest(
                    knowledgeTags = request.knowledgeTags,
                    count = request.count,
                    source = "AI"
                )
            )
            applyTimeout(RECOMMENDATION_GENERATE_TIMEOUT_MILLIS)
        }.requireApiData<BackendRecommendationGenerateDTO>()
        response.items.map(::toRecommendationItem)
    }

    /** 删除推荐练习题。 */
    suspend fun deleteRecommendationItem(userId: Long, itemId: Long): Result<Unit> =
        backendUnit {
            backendHttp.delete(
                backendUrls.api("recommendations/${requirePublicId("recommendation", itemId)}")
            ).requireApiData<JsonElement>()
        }

    /** 获取用户指定周的周计划。 */
    suspend fun getWeekPlans(userId: Long, weekStart: String): Result<WeekPlansResponse> =
        backendRequest {
            val dto = backendHttp.get(
                backendUrls.api("plans/week?weekStart=$weekStart")
            ).requireApiData<BackendWeekPlansDTO>()
            dto.tasks.map { task ->
                planTasksByPlanId[task.planPublicId] =
                    (planTasksByPlanId[task.planPublicId].orEmpty() + task)
                        .distinctBy { it.publicId }
                toStudyPlanItem(task)
            }.let { tasks ->
                WeekPlansResponse(
                    weekStart = dto.weekStart,
                    weekEnd = dto.weekEnd,
                    tasks = tasks
                )
            }
        }

    /** 创建学习计划项。 */
    suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem> =
        backendRequest {
            val dto = backendHttp.post(backendUrls.api("plans")) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendPlanCreateRequest(
                        title = request.title,
                        description = "",
                        planType = request.planType,
                        startDate = request.startDate,
                        endDate = request.endDate,
                        isLongTerm = request.isLongTerm,
                        tasks = listOf(
                            BackendPlanTaskInputDTO(
                                title = request.title,
                                date = request.startDate,
                                startTime = "09:00",
                                endTime = "10:00",
                                type = request.planType,
                                note = "",
                                isCompleted = false
                            )
                        )
                    )
                )
            }.requireApiData<BackendPlanDTO>()
            val tasks = dto.tasks.map { task ->
                BackendPlanTaskDTO(
                    publicId = task.publicId,
                    planPublicId = dto.publicId,
                    title = task.title,
                    date = task.date,
                    startTime = task.startTime,
                    endTime = task.endTime,
                    type = task.type,
                    note = task.note,
                    isCompleted = task.isCompleted,
                    status = task.status
                )
            }
            planTasksByPlanId[dto.publicId] = tasks
            planMetaByPlanId[dto.publicId] = CachedPlanMeta(
                planType = dto.planType.ifBlank { request.planType },
                startDate = dto.startDate.ifBlank { request.startDate },
                endDate = dto.endDate.ifBlank { request.endDate },
                isLongTerm = request.isLongTerm || dto.planType.equals("LONG_TERM", ignoreCase = true)
            )
            tasks.firstOrNull()?.let(::toStudyPlanItem)
                ?: error("created plan returned no task")
        }

    /** 更新学习计划项。 */
    suspend fun patchPlan(planId: Long, request: PlanPatchRequest): Result<StudyPlanItem> =
        backendRequest {
            val backendPlanId = planIdByTaskLegacy[planId]
                ?: error("No backend plan mapping for task=$planId")
            val backendTaskId = taskPublicIdByLegacy[planId]
                ?: error("No backend task mapping for task=$planId")
            if (
                request.status != null &&
                request.title == null &&
                request.endDate == null &&
                request.startDate == null &&
                request.planType == null &&
                request.isLongTerm == null
            ) {
                val completed = request.status.equals("COMPLETED", ignoreCase = true)
                val task = backendHttp.patch(
                    backendUrls.api("plans/tasks/$backendTaskId")
                ) {
                    contentType(ContentType.Application.Json)
                    setBody(
                        BackendPlanTaskUpdateRequest(
                            planPublicId = backendPlanId,
                            isCompleted = completed
                        )
                    )
                }.requireApiData<BackendPlanTaskResponseDTO>()
                planTasksByPlanId[backendPlanId] = planTasksByPlanId[backendPlanId]
                    .orEmpty()
                    .map { cached ->
                        if (cached.publicId == backendTaskId) {
                            cached.copy(
                                isCompleted = completed,
                                status = if (completed) "COMPLETED" else "PENDING"
                            )
                        } else {
                            cached
                        }
                    }
                return@backendRequest toStudyPlanItem(
                    BackendPlanTaskDTO(
                        publicId = task.publicId,
                        planPublicId = backendPlanId,
                        title = task.title,
                        date = task.date,
                        startTime = task.startTime,
                        endTime = task.endTime,
                        type = task.type,
                        note = task.note,
                        isCompleted = task.isCompleted,
                        status = task.status
                    )
                )
            }
            val currentTasks = planTasksByPlanId[backendPlanId]
                ?: error("No cached tasks for plan=$backendPlanId")
            val editedIndex = currentTasks.indexOfFirst { stablePublicId(it.publicId) == planId }
            val updatedTasks = currentTasks.map { task ->
                if (stablePublicId(task.publicId) == planId) {
                    task.copy(
                        title = request.title ?: task.title,
                        date = request.startDate ?: task.date,
                        type = request.planType ?: task.type,
                        isCompleted = request.status?.equals("COMPLETED", ignoreCase = true)
                            ?: task.isCompleted,
                        status = request.status ?: task.status
                    )
                } else {
                    task
                }
            }
            val editedTask = updatedTasks.getOrNull(editedIndex)
            val dto = backendHttp.patch(backendUrls.api("plans/$backendPlanId")) {
                contentType(ContentType.Application.Json)
                setBody(
                    BackendPlanUpdateRequest(
                        title = request.title,
                        planType = request.planType,
                        startDate = request.startDate,
                        endDate = request.endDate,
                        status = request.status,
                        isLongTerm = request.isLongTerm,
                        tasks = updatedTasks.map { task ->
                            BackendPlanTaskInputDTO(
                                publicId = task.publicId,
                                title = task.title,
                                date = task.date,
                                startTime = task.startTime,
                                endTime = task.endTime,
                                type = task.type,
                                note = task.note,
                                isCompleted = task.isCompleted
                            )
                        }
                    )
                )
            }.requireApiData<BackendPlanDTO>()
            val refreshed = dto.tasks.map { task ->
                BackendPlanTaskDTO(
                    publicId = task.publicId,
                    planPublicId = dto.publicId,
                    title = task.title,
                    date = task.date,
                    startTime = task.startTime,
                    endTime = task.endTime,
                    type = task.type,
                    note = task.note,
                    isCompleted = task.isCompleted,
                    status = task.status
                )
            }
            planTasksByPlanId[dto.publicId] = refreshed
            refreshed.forEach { task ->
                val taskLegacyId = stablePublicId(task.publicId)
                planIdByTaskLegacy[taskLegacyId] = dto.publicId
                taskPublicIdByLegacy[taskLegacyId] = task.publicId
            }
            val prevMeta = planMetaByPlanId[dto.publicId]
            val resolvedType = dto.planType.ifBlank {
                request.planType ?: prevMeta?.planType.orEmpty()
            }
            planMetaByPlanId[dto.publicId] = CachedPlanMeta(
                planType = resolvedType,
                startDate = dto.startDate.ifBlank {
                    request.startDate ?: prevMeta?.startDate.orEmpty()
                },
                endDate = dto.endDate.ifBlank {
                    request.endDate ?: prevMeta?.endDate.orEmpty()
                },
                isLongTerm = request.isLongTerm
                    ?: prevMeta?.isLongTerm
                    ?: resolvedType.equals("LONG_TERM", ignoreCase = true)
            )
            val matchedTask = refreshed.firstOrNull { stablePublicId(it.publicId) == planId }
                ?: editedTask?.let { target ->
                    refreshed.getOrNull(editedIndex)?.takeIf {
                        it.title == target.title &&
                            it.date == target.date &&
                            it.startTime == target.startTime &&
                            it.endTime == target.endTime
                    } ?: refreshed.firstOrNull {
                        it.title == target.title &&
                            it.date == target.date &&
                            it.startTime == target.startTime &&
                            it.endTime == target.endTime
                    } ?: refreshed.firstOrNull {
                        it.title == target.title && it.date == target.date
                    }
                }
                ?: refreshed.getOrNull(editedIndex)
                ?: refreshed.firstOrNull()
            matchedTask?.let(::toStudyPlanItem)
                ?: error("updated plan did not return the task")
        }

    /** 删除学习计划项。 */
    suspend fun deletePlan(userId: Long, planId: Long): Result<DeletePlanResponse> =
        backendRequest {
            val backendPlanId = planIdByTaskLegacy[planId]
                ?: error("No backend plan mapping for task=$planId")
            backendHttp.delete(backendUrls.api("plans/$backendPlanId"))
                .requireApiData<JsonElement>()
            planTasksByPlanId.remove(backendPlanId)
            planMetaByPlanId.remove(backendPlanId)
            DeletePlanResponse(deleted = true, id = planId)
        }

    /** 删除单个计划任务，不影响该任务所属计划的其他任务。 */
    suspend fun deletePlanTask(userId: Long, taskId: Long): Result<DeletePlanResponse> =
        backendRequest {
            val backendPlanId = planIdByTaskLegacy[taskId]
                ?: error("No backend plan mapping for task=$taskId")
            val backendTaskId = taskPublicIdByLegacy[taskId]
                ?: error("No backend task mapping for task=$taskId")
            backendHttp.delete(
                backendUrls.api("plans/$backendPlanId/tasks/$backendTaskId")
            ).requireApiData<JsonElement>()
            planTasksByPlanId[backendPlanId] = planTasksByPlanId[backendPlanId]
                .orEmpty()
                .filterNot { it.publicId == backendTaskId }
            planIdByTaskLegacy.remove(taskId)
            taskPublicIdByLegacy.remove(taskId)
            DeletePlanResponse(deleted = true, id = taskId)
        }

    /** 获取用户周报。 */
    suspend fun getWeeklyReport(userId: Long): Result<WeeklyReport> = backendRequest {
        val report = backendHttp.get(backendUrls.api("reports/weekly"))
            .requireApiData<BackendWeeklyReportDTO>()
        WeeklyReport(
            weekStart = report.weekStart,
            weekEnd = report.weekEnd,
            totalProblems = report.problemCount,
            correctProblems = report.correctCount,
            totalRecites = report.reciteCount,
            avgReciteAccuracy = report.averageAccuracy,
            dailyStats = report.daily.map { item ->
                DailyStat(
                    date = item.date,
                    problems = item.problemCount,
                    correctProblems = item.correctCount,
                    recites = item.reciteCount,
                    avgReciteAccuracy = item.averageAccuracy
                )
            },
            knowledgeTags = report.knowledgeTags.map { item ->
                KnowledgeTagStat(
                    knowledgeTag = item.knowledgeTag,
                    problemCount = item.problemCount,
                    wrongCount = item.wrongCount
                )
            }
        )
    }

    /** 周报 AI 解读 SSE；统计由 business-api 计算，客户端只消费解读流。 */
    suspend fun streamWeeklyReportInterpretation(
        weekStart: String,
        onEvent: suspend (SseStreamEvent) -> Unit
    ): Result<Unit> {
        return try {
            authenticated.sseClient.stream(
                "reports/weekly/interpret/stream",
                requestTimeoutMillis = ASSISTANT_STREAM_TIMEOUT_MILLIS
            ) {
                method = HttpMethod.Post
                contentType(ContentType.Application.Json)
                setBody(BackendWeeklyReportInterpretRequest(weekStart = weekStart))
            }.collect { event ->
                onEvent(event.toLegacyStreamEvent())
            }
            Result.success(Unit)
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    private fun io.ktor.client.request.HttpRequestBuilder.applyTimeout(requestTimeoutMillis: Long?) {
        if (requestTimeoutMillis == null) return
        timeout {
            this.requestTimeoutMillis = requestTimeoutMillis
            this.socketTimeoutMillis = requestTimeoutMillis
        }
    }

    /** 判断异常是否因"没有激活的学习空间"导致。 */
    fun isNoActiveSpaceError(error: Throwable?): Boolean {
        if (error == null) return false
        if (error.isNoActiveSpace()) return true
        val message = buildString {
            append(error.message.orEmpty())
            append(' ')
            append(error.cause?.message.orEmpty())
        }
        return message.contains("NO_ACTIVE_SPACE", ignoreCase = true) ||
            message.contains("当前用户没有激活的学习空间") ||
            message.contains("请先创建或激活学习空间") ||
            message.contains("请先选择或创建学习空间") ||
            message.contains("code=4091", ignoreCase = true)
    }

    private suspend fun <T> backendRequest(block: suspend () -> T): Result<T> {
        return try {
            Result.success(block())
        } catch (error: Throwable) {
            if (error is CancellationException) throw error
            Result.failure(error)
        }
    }

    private suspend fun backendUnit(block: suspend () -> Unit): Result<Unit> =
        backendRequest {
            block()
        }

    private fun toSpaceItem(dto: BackendSpaceDTO): SpaceItem {
        val legacyId = stablePublicId(dto.id)
        registerPublicId("space", legacyId, dto.id)
        return SpaceItem(
            id = legacyId,
            publicId = dto.id,
            name = dto.name,
            templateType = dto.templateType,
            description = dto.description,
            goal = dto.goal,
            targetDate = dto.targetDate,
            targetExamDate = dto.targetDate,
            examDate = dto.targetDate,
            isActive = dto.isActive,
            createdAt = dto.createdAt,
            updatedAt = dto.updatedAt
        )
    }

    private fun toWrongBookItem(dto: BackendWrongBookItemDTO): WrongBookItem {
        val legacyId = stablePublicId(dto.publicId)
        registerPublicId("wrongbook", legacyId, dto.publicId)
        return WrongBookItem(
            id = legacyId,
            sourceType = dto.source.lowercase(),
            questionText = dto.questionText,
            wrongAnswer = dto.wrongAnswer,
            correctAnswer = dto.correctAnswer,
            knowledgeTag = dto.knowledgeTag,
            priority = dto.priority,
            note = dto.note,
            errorCount = dto.errorCount,
            updatedAt = dto.updatedAt
        )
    }

    private fun toRecommendationItem(dto: BackendRecommendationItemDTO): RecommendationItem {
        val legacyId = stablePublicId(dto.publicId)
        registerPublicId("recommendation", legacyId, dto.publicId)
        return RecommendationItem(
            id = legacyId,
            questionText = dto.question,
            knowledgeTag = dto.knowledgeTags.firstOrNull().orEmpty(),
            reason = dto.reason,
            answerText = dto.answerText,
            priority = dto.priority,
            createdAt = dto.createdAt
        )
    }

    private fun toReciteArticleItem(dto: BackendReciteArticleDTO): ReciteArticleItem {
        val legacyId = stablePublicId(dto.publicId)
        registerPublicId("recite", legacyId, dto.publicId)
        return ReciteArticleItem(
            id = legacyId,
            userId = 0L,
            title = dto.title,
            content = dto.content,
            createdAt = dto.createdAt,
            updatedAt = dto.updatedAt
        )
    }

    private fun toStudyPlanItem(dto: BackendPlanTaskDTO): StudyPlanItem {
        val legacyId = stablePublicId(dto.publicId)
        planIdByTaskLegacy[legacyId] = dto.planPublicId
        taskPublicIdByLegacy[legacyId] = dto.publicId
        val meta = planMetaByPlanId[dto.planPublicId]
        val resolvedType = dto.type.ifBlank { meta?.planType.orEmpty() }
        val resolvedStartDate = meta?.startDate?.takeIf { it.isNotBlank() } ?: dto.date
        val resolvedEndDate = meta?.endDate?.takeIf { it.isNotBlank() } ?: dto.date
        return StudyPlanItem(
            id = legacyId,
            userId = 0L,
            planType = resolvedType,
            title = dto.title,
            startDate = resolvedStartDate,
            endDate = resolvedEndDate,
            isLongTerm = meta?.isLongTerm ?: resolvedType.equals("LONG_TERM", ignoreCase = true),
            status = dto.status.ifBlank {
                if (dto.isCompleted) "COMPLETED" else "PENDING"
            },
            createdAt = "",
            updatedAt = ""
        )
    }

    private fun nextIdempotencyKey(): String =
        "mobile-${Random.nextLong().toULong().toString(16)}"

    private suspend fun ensureAssistantConversation(userId: Long): String {
        val cacheKey = currentAssistantConversationKey(userId)
        assistantConversationIdFor(cacheKey)?.let { return it }
        val page = backendHttp.get(
            backendUrls.api("assistant/conversations?limit=1")
        ).requireApiData<BackendConversationPageDTO>()
        val existing = page.items.firstOrNull()?.id
        val conversationId = existing ?: backendHttp.post(
            backendUrls.api("assistant/conversations")
        ) {
            contentType(ContentType.Application.Json)
            setBody(
                BackendCreateConversationRequest(
                    spaceId = cacheKey.spacePublicId,
                    title = "新对话"
                )
            )
        }.requireApiData<BackendConversationDTO>().id
        assistantConversationIds[cacheKey] = conversationId
        return conversationId
    }

    private suspend fun currentAssistantConversationKey(userId: Long): AssistantConversationKey {
        val currentSpace = toSpaceItem(
            backendHttp.get(backendUrls.api("spaces/current"))
                .requireApiData<BackendSpaceDTO>()
        )
        return AssistantConversationKey(
            userId = userId,
            spacePublicId = currentSpace.publicId
        )
    }

    private fun assistantConversationIdFor(key: AssistantConversationKey): String? =
        assistantConversationIds[key]

    private fun SseEvent.toLegacyStreamEvent(): SseStreamEvent {
        val terminal = event in setOf("done", "error", "cancelled", "input_required")
        return SseStreamEvent(
            event = event,
            runId = runId,
            resourceId = resourceId,
            seq = seq,
            field = json.stringField("field"),
            stage = json.stringField("stage"),
            delta = json.stringField("delta"),
            error = json.stringField("errorCode"),
            message = json.stringField("message"),
            done = terminal,
            isError = event == "error",
            isCancelled = event == "cancelled",
            payload = json.takeIf {
                event in setOf("final", "input_required", "tool_result")
            },
            rawData = data
        )
    }

    private fun JsonElement?.stringField(name: String): String? =
        (this as? JsonObject)?.get(name)?.jsonPrimitive?.contentOrNull

    private fun registerPublicId(kind: String, legacyId: Long, publicId: String) {
        idMaps.getOrPut(kind) { mutableMapOf() }[legacyId] = publicId
    }

    private fun requirePublicId(kind: String, legacyId: Long): String {
        return idMaps[kind]?.get(legacyId)
            ?: error("No backend $kind mapping for id=$legacyId")
    }
}

private fun stablePublicId(value: String): Long {
    var hash = 1125899906842597L
    value.forEach { character ->
        hash = 31L * hash + character.code
    }
    return hash and Long.MAX_VALUE
}

@Serializable
private data class BackendSpaceDTO(
    val id: String,
    val name: String,
    val description: String = "",
    val goal: String = "",
    val templateType: String = "",
    val targetDate: String? = null,
    val isActive: Boolean = false,
    val createdAt: String? = null,
    val updatedAt: String? = null
)

@Serializable
private data class BackendSpaceTemplateDTO(
    val category: String = "",
    val templateType: String,
    val name: String,
    val defaultName: String,
    val defaultSecondaryFeatures: List<String> = emptyList()
)

@Serializable
private data class BackendCreateSpaceRequest(
    val name: String,
    val description: String,
    val goal: String,
    val templateType: String,
    val targetDate: String? = null
)

@Serializable
private data class BackendUpdateSpaceRequest(
    val name: String? = null,
    val description: String? = null,
    val goal: String? = null,
    val templateType: String? = null,
    val targetDate: String? = null,
    val clearTargetDate: Boolean = false
)

@Serializable
private data class BackendAssistantPersonaDTO(
    val assistantName: String,
    val avatarKey: String,
    val bio: String,
    val updatedAt: String? = null
)

@Serializable
private data class BackendAssistantPersonaUpdateRequest(
    val assistantName: String,
    val avatarKey: String,
    val bio: String
)

@Serializable
private data class BackendWorkspaceConfigDTO(
    val secondaryFeatures: List<String> = emptyList(),
    val updatedAt: String? = null
)

@Serializable
private data class BackendWorkspaceConfigUpdateRequest(
    val secondaryFeatures: List<String>
)

@Serializable
private data class BackendReadingMaterialPageDTO(
    val items: List<BackendReadingMaterialDTO> = emptyList(),
    val page: Int = 1,
    val size: Int = 20,
    val total: Int = 0,
    val hasNext: Boolean = false
)
@Serializable
private data class BackendReadingMaterialDTO(
    val id: String,
    val title: String,
    val summary: String = "",
    val sourceType: String = "OFFICIAL",
    val parseStatus: String = "READY",
    val version: Int = 1,
    val progressPercent: Double = 0.0,
    val updatedAt: String = ""
)

@Serializable
private data class BackendReadingSectionDTO(
    val id: String,
    val index: Int,
    val pageNo: Int,
    val title: String = "",
    val text: String,
    val anchor: String
)

private fun BackendReadingSectionDTO.toReadingSectionSummary(): ReadingSectionSummary =
    ReadingSectionSummary(
        index = index,
        pageNo = pageNo,
        title = title,
        anchor = anchor
    )

@Serializable
private data class BackendReadingContentDTO(
    val material: BackendReadingMaterialDTO,
    val previous: BackendReadingSectionDTO? = null,
    val current: BackendReadingSectionDTO,
    val next: BackendReadingSectionDTO? = null,
    val progress: Double = 0.0
)

@Serializable
private data class BackendReadingProgressRequest(
    val anchor: String,
    val percent: Double
)

@Serializable
private data class BackendWrongBookPageDTO(
    val items: List<BackendWrongBookItemDTO> = emptyList()
)

@Serializable
private data class BackendWrongBookItemDTO(
    val publicId: String,
    val itemId: String = "",
    val knowledgeTag: String = "",
    val source: String = "PHOTO",
    val sourceRecordId: String = "",
    val questionText: String = "",
    val wrongAnswer: String = "",
    val correctAnswer: String = "",
    val note: String = "",
    val priority: Int = 3,
    val errorCount: Int = 0,
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Serializable
private data class BackendWrongBookAddRequest(
    val itemId: String,
    val knowledgeTag: String,
    val sourceRecordId: String,
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val note: String,
    val priority: Int
)

@Serializable
private data class BackendWrongBookManualAddRequest(
    val questionText: String,
    val wrongAnswer: String,
    val correctAnswer: String,
    val knowledgeTag: String,
    val priority: Int
)

@Serializable
private data class BackendWrongBookUpdateRequest(
    val knowledgeTag: String? = null,
    val priority: Int? = null,
    val note: String? = null
)

@Serializable
private data class BackendWrongBookCleanupRequest(
    val rawText: String,
    val sourceRecordId: String,
    val textKind: String
)

@Serializable
private data class BackendWrongBookCleanupResponse(
    val rawText: String = "",
    val correctedText: String = "",
    val confidence: Double = 0.0,
    val needsConfirmation: Boolean = true,
    val autoApplied: Boolean = false
)

@Serializable
private data class BackendKnowledgeTagPageDTO(
    val items: List<BackendKnowledgeTagDTO> = emptyList()
)

@Serializable
private data class BackendKnowledgeTagDTO(
    val knowledgeTag: String,
    val masteryLevel: Int = 1,
    val wrongCount: Int = 0,
    val updatedAt: String = ""
)

@Serializable
private data class BackendRecommendationPageDTO(
    val items: List<BackendRecommendationItemDTO> = emptyList()
)

@Serializable
private data class BackendRecommendationGenerateDTO(
    val groupId: String = "",
    val items: List<BackendRecommendationItemDTO> = emptyList(),
    val source: String = "AI",
    val deduplicatedCount: Int = 0
)

@Serializable
private data class BackendRecommendationItemDTO(
    val publicId: String = "",
    val groupId: String = "",
    val question: String,
    val answerText: String = "",
    val knowledgeTags: List<String> = emptyList(),
    val reason: String = "",
    val priority: Int = 3,
    val source: String = "AI",
    val createdAt: String = ""
)

@Serializable
private data class BackendRecommendationGenerateRequest(
    val knowledgeTags: List<String>,
    val count: Int,
    val source: String
)

@Serializable
private data class BackendWeeklyReportDTO(
    val weekStart: String,
    val weekEnd: String,
    val problemCount: Int = 0,
    val correctCount: Int = 0,
    val reciteCount: Int = 0,
    val averageAccuracy: Double = 0.0,
    val daily: List<BackendDailyReportDTO> = emptyList(),
    val knowledgeTags: List<BackendKnowledgeTagStatDTO> = emptyList()
)

@Serializable
private data class BackendWeeklyReportInterpretRequest(
    val weekStart: String
)

@Serializable
private data class BackendDailyReportDTO(
    val date: String,
    val problemCount: Int = 0,
    val correctCount: Int = 0,
    val reciteCount: Int = 0,
    val averageAccuracy: Double = 0.0
)

@Serializable
private data class BackendKnowledgeTagStatDTO(
    val knowledgeTag: String,
    val problemCount: Int = 0,
    val wrongCount: Int = 0
)

@Serializable
private data class BackendConversationPageDTO(
    val items: List<BackendConversationDTO> = emptyList(),
    val nextCursor: String = "",
    val hasNext: Boolean = false
)

@Serializable
private data class BackendPendingApprovalDTO(
    val runId: String = "",
    val sequenceNo: Int = 0,
    val toolName: String = "",
    val prompt: String = "",
    val preview: JsonElement? = null,
    val expiresAt: String = "",
    val actions: List<String> = emptyList()
)

@Serializable
private data class BackendConversationDTO(
    val id: String,
    val spaceId: String = "",
    val title: String = "",
    val state: String = "",
    val activeRunId: String? = null,
    val lastRunId: String = "",
    val lastMessageAt: String = "",
    val createdAt: String = "",
    val updatedAt: String = "",
    val pendingApproval: BackendPendingApprovalDTO? = null,
    val pendingInputPrompt: String = "",
    val pendingInputExpiresAt: String = ""
)

@Serializable
private data class BackendCreateConversationRequest(
    val spaceId: String,
    val title: String
)

@Serializable
private data class BackendRenameConversationRequest(
    val title: String
)

@Serializable
private data class BackendMessagePageDTO(
    val items: List<BackendMessageDTO> = emptyList(),
    val nextCursor: String = "",
    val hasNext: Boolean = false
)

@Serializable
private data class BackendMessageDTO(
    val id: String,
    val conversationId: String,
    val role: String,
    val content: String,
    val runId: String = "",
    val createdAt: String = ""
)

@Serializable
private data class BackendAssistantMessageRequest(
    val content: String,
    val clientMessageId: String
)

@Serializable
private data class BackendAssistantApprovalRequest(
    val decision: String,
    val sequenceNo: Int,
    val content: String
)

private data class AssistantConversationKey(
    val userId: Long,
    val spacePublicId: String
)

@Serializable
private data class BackendProfileUpdateRequest(
    val username: String,
    val displayName: String,
    val avatarKey: String,
    val grade: String? = null,
    val currentPassword: String? = null,
    val newPassword: String? = null
)

@Serializable
private data class BackendProfileDTO(
    val publicId: String,
    val username: String,
    val displayName: String,
    val avatarKey: String = "book",
    val grade: String? = null
)

@Serializable
private data class BackendPhotoOcrRequest(
    val imageBase64: String,
    val mimeType: String = "image/jpeg"
)

@Serializable
private data class BackendPhotoOcrResponseDTO(
    val text: String = "",
    val engine: String = "",
    val model: String = "",
    val confidence: Double = 0.0,
    val minConfidence: Double = 0.0,
    val inferenceMs: Double = 0.0
)

private data class CachedPlanMeta(
    val planType: String,
    val startDate: String,
    val endDate: String,
    val isLongTerm: Boolean
)

@Serializable
private data class BackendPhotoQuestionRequest(
    val clientOcrText: String,
    val fileRef: String,
    val imageBase64: String,
    val mimeType: String
)

@Serializable
private data class BackendFeatureTextRequest(
    val scene: String,
    val prompt: String,
    val context: String
)

@Serializable
private data class BackendQuickReaderRequest(
    val selectedText: String,
    val anchor: String,
    val action: String,
    val question: String,
    val messages: List<QuickReaderMessage> = emptyList()
)

@Serializable
private data class BackendPhotoAnswerRequest(
    val judgeSessionId: String,
    val clientOcrText: String,
    val fileRef: String,
    val imageBase64: String,
    val mimeType: String
)

@Serializable
private data class BackendPhotoSolveDTO(
    val mode: String = "SOLVE",
    val problemRecordId: String = "",
    val judgeSessionId: String = "",
    val questionText: String = "",
    val solution: BackendPhotoSolutionDTO,
    val expiresAt: String = "",
    val resultSource: String = ""
)

@Serializable
private data class BackendPhotoSolutionDTO(
    val answer: String,
    val analysis: String = "",
    val knowledgeTags: List<String> = emptyList()
)

@Serializable
private data class BackendPhotoJudgeDTO(
    val mode: String = "JUDGE",
    val problemRecordId: String = "",
    val judgeSessionId: String = "",
    val isCorrect: Boolean = false,
    val score: Int = 0,
    val errorType: String = "",
    val explanation: String = "",
    val analysis: String = "",
    val knowledgeTags: List<String> = emptyList(),
    val resultSource: String = ""
)

@Serializable
private data class BackendReciteConfirmRequest(
    val idempotencyKey: String,
    val confirmed: Boolean
)

@Serializable
private data class BackendReciteCheckResultDTO(
    val sessionId: String = "",
    val articlePublicId: String = "",
    val articleTitle: String = "",
    val targetText: String = "",
    val asrText: String = "",
    val normalizedAsrText: String = "",
    val asrConfidence: Double = 0.0,
    val accuracy: Double,
    val missingWords: List<String> = emptyList(),
    val wrongWords: List<String> = emptyList(),
    val lowConfidenceWords: List<String> = emptyList(),
    val suggestion: String = "",
    val lowAccuracy: Boolean = false,
    val comparisonVersion: String = "",
    val suggestionSource: String = "",
    val suggestedActions: List<BackendReciteSuggestedActionDTO> = emptyList(),
    val finishedAt: String = ""
)

@Serializable
private data class BackendReciteSuggestedActionDTO(
    val type: String,
    val label: String
)

@Serializable
private data class BackendReciteWSMessage(
    val type: String,
    val data: String = "",
    val mimeType: String = "",
    val sampleRateHz: Int? = null,
    val channels: Int? = null,
    val language: String = "",
    val text: String = "",
    val confidence: Double = 0.0,
    val reciteSessionId: String = "",
    val errorCode: String = "",
    val message: String = ""
)

@Serializable
private data class BackendReciteCheckSessionDTO(
    val sessionId: String,
    val articlePublicId: String = "",
    val articleTitle: String = "",
    val targetText: String = "",
    val startedAt: String = "",
    val expiresAt: String = ""
)

@Serializable
private data class BackendReciteTranscriptRequest(
    val asrText: String,
    val asrConfidence: Double,
    val lowConfidenceWords: List<String> = emptyList()
)

@Serializable
private data class BackendReciteArticlePageDTO(
    val items: List<BackendReciteArticleDTO> = emptyList()
)

@Serializable
private data class BackendReciteArticleDTO(
    val publicId: String,
    val title: String,
    val content: String,
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Serializable
private data class BackendReciteArticleCreateRequest(
    val title: String,
    val content: String,
    val sourceType: String = "MANUAL",
    val sourceMaterialId: String = "",
    val sourceSectionId: String = ""
)

@Serializable
private data class BackendReciteArticleUpdateRequest(
    val title: String,
    val content: String
)

@Serializable
private data class BackendWeekPlansDTO(
    val weekStart: String,
    val weekEnd: String,
    val tasks: List<BackendPlanTaskDTO> = emptyList()
)

@Serializable
private data class BackendPlanTaskDTO(
    val publicId: String = "",
    val planPublicId: String = "",
    val title: String = "",
    val date: String = "",
    val startTime: String = "",
    val endTime: String = "",
    val type: String = "",
    val note: String = "",
    val isCompleted: Boolean = false,
    val status: String = ""
)

@Serializable
private data class BackendPlanDTO(
    val publicId: String,
    val title: String = "",
    val description: String = "",
    val planType: String = "",
    val startDate: String = "",
    val endDate: String = "",
    val status: String = "",
    val source: String = "",
    val isLongTerm: Boolean = false,
    val tasks: List<BackendPlanTaskResponseDTO> = emptyList(),
    val createdAt: String = "",
    val updatedAt: String = ""
)

@Serializable
private data class BackendPlanTaskResponseDTO(
    val publicId: String = "",
    val planPublicId: String = "",
    val title: String = "",
    val date: String = "",
    val startTime: String = "",
    val endTime: String = "",
    val type: String = "",
    val note: String = "",
    val isCompleted: Boolean = false,
    val status: String = ""
)

@Serializable
private data class BackendPlanCreateRequest(
    val title: String,
    val description: String,
    val planType: String,
    val startDate: String,
    val endDate: String,
    val status: String? = null,
    val isLongTerm: Boolean = false,
    val tasks: List<BackendPlanTaskInputDTO>
)

@Serializable
private data class BackendPlanUpdateRequest(
    val title: String? = null,
    val planType: String? = null,
    val startDate: String? = null,
    val endDate: String? = null,
    val status: String? = null,
    val isLongTerm: Boolean? = null,
    val tasks: List<BackendPlanTaskInputDTO>? = null
)

@Serializable
private data class BackendPlanTaskInputDTO(
    val publicId: String = "",
    val title: String,
    val date: String,
    val startTime: String,
    val endTime: String,
    val type: String,
    val note: String,
    val isCompleted: Boolean
)

@Serializable
private data class BackendPlanTaskUpdateRequest(
    val planPublicId: String,
    val isCompleted: Boolean
)
