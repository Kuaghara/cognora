package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.PhotoAnalyzeRequest
import com.eduapp.backen.api.dto.PhotoAnalyzeResponse
import com.eduapp.backen.api.dto.ReciteAnalyzeRequest
import com.eduapp.backen.api.dto.ReciteAnalyzeResponse
import com.eduapp.backen.domain.exception.AppException
import com.eduapp.backen.domain.usecase.AnalyzeService
import com.eduapp.backen.integration.ai.deepseek.DeepSeekPhotoJudgeGateway
import com.eduapp.backen.integration.ai.deepseek.DeepSeekReciteAdviceGateway
import com.eduapp.backen.plugin.RequestIdKey
import io.ktor.server.request.receive
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

fun Route.analyzeRoutes() = route("/api/analyze") {
    post("/photo") {
        val r = call.receive<PhotoAnalyzeRequest>()
        val resp = withContext(Dispatchers.IO) {
            call.di<AnalyzeService>().analyzePhoto(r.userId, r.questionText, r.ocrText, r.standardAnswer, persist = true)
        }
        call.respondOk(resp)
    }

    post("/recite") {
        val r = call.receive<ReciteAnalyzeRequest>()
        val resp = withContext(Dispatchers.IO) {
            call.di<AnalyzeService>().analyzeRecite(r.userId, r.standardText, r.asrText, persist = true)
        }
        call.respondOk(resp)
    }

    // ── 真流式 SSE：DeepSeek 原生 token 级实时输出 ─────────────────

    post("/photo/stream") {
        val r = call.receive<PhotoAnalyzeRequest>()
        val requestId = call.attributes.getOrNull(RequestIdKey) ?: "N/A"
        val service = call.di<AnalyzeService>()
        val gateway = call.di<DeepSeekPhotoJudgeGateway>()

        call.respondSse {
            coroutineScope {
                val cancelled = this@respondSse.cancelled
                var deltaCount = 0L
                val deltaChannel = Channel<String>(Channel.UNLIMITED)
                val consumer = launch {
                    for (token in deltaChannel) {
                        if (cancelled.get()) break
                        send("delta", sseDelta("explanation", token, ++deltaCount, "judge"))
                    }
                }

                try {
                    send("meta", sseMeta(requestId, "photo"))
                    send("progress", sseProgress("judge_photo", "正在连接 AI 判题引擎", 5))

                    val explicit = r.standardAnswer?.trim().orEmpty()
                    val result = if (explicit.isNotBlank()) {
                        gateway.streamJudgedWithStandard(
                            r.questionText, explicit, r.ocrText,
                            onDelta = { deltaChannel.trySend(it) },
                            isCancelled = cancelled::get
                        )
                    } else {
                        gateway.streamJudgedDirect(
                            r.questionText, r.ocrText,
                            onDelta = { deltaChannel.trySend(it) },
                            isCancelled = cancelled::get
                        )
                    }

                    deltaChannel.close()
                    consumer.join()

                    if (result != null) {
                        val response = PhotoAnalyzeResponse(result.isCorrect, result.score, result.errorType, result.explanation, result.standardAnswer, result.explanation, result.knowledgeTags)
                        service.persistStreamedPhotoResult(r.userId, r.questionText, r.ocrText, response)
                        send("final", sseFinal(PhotoAnalyzeResponse.serializer(), response))
                        send("done", SSE_DONE_DATA)
                    } else {
                        send("progress", sseProgress("fallback", "流式暂时不可用，正在切换阻塞模式", 60))
                        val fallback = withContext(Dispatchers.IO) {
                            service.analyzePhoto(r.userId, r.questionText, r.ocrText, r.standardAnswer, persist = true)
                        }
                        fallback.explanation.chunked(14).forEach { part ->
                            if (cancelled.get()) return@coroutineScope
                            send("delta", sseDelta("explanation", part, ++deltaCount, "fallback"))
                        }
                        send("final", sseFinal(PhotoAnalyzeResponse.serializer(), fallback))
                        send("done", SSE_DONE_DATA)
                    }
                } catch (ex: CancellationException) {
                    deltaChannel.close()
                } catch (ex: AppException) {
                    deltaChannel.close()
                    runCatching { send("error", sseError(ex.errorCode.toString(), ex.message)); send("done", SSE_DONE_DATA) }
                } catch (ex: Throwable) {
                    deltaChannel.close()
                    runCatching { send("error", sseError("STREAM_ERROR", ex.message ?: "流式处理失败")); send("done", SSE_DONE_DATA) }
                }
            }
        }
    }

    post("/recite/stream") {
        val r = call.receive<ReciteAnalyzeRequest>()
        val requestId = call.attributes.getOrNull(RequestIdKey) ?: "N/A"
        val service = call.di<AnalyzeService>()
        val gateway = call.di<DeepSeekReciteAdviceGateway>()

        call.respondSse {
            coroutineScope {
                val cancelled = this@respondSse.cancelled
                var deltaCount = 0L
                val deltaChannel = Channel<String>(Channel.UNLIMITED)
                val consumer = launch {
                    for (token in deltaChannel) {
                        if (cancelled.get()) break
                        send("delta", sseDelta("suggestion", token, ++deltaCount, "advice"))
                    }
                }

                try {
                    send("meta", sseMeta(requestId, "recite"))
                    send("progress", sseProgress("compare_text", "正在比对文本", 15))

                    val response = withContext(Dispatchers.IO) {
                        service.analyzeRecite(r.userId, r.standardText, r.asrText, persist = true)
                    }

                    send("progress", sseProgress("advice", "正在生成 AI 改进建议", 50))
                    val streamed = gateway.streamReciteSuggestion(
                        r.standardText, r.asrText, response.missingWords,
                        onDelta = { deltaChannel.trySend(it) },
                        isCancelled = cancelled::get
                    )

                    deltaChannel.close()
                    consumer.join()

                    val finalResponse = if (!streamed.isNullOrBlank()) response.copy(suggestion = streamed) else response
                    send("final", sseFinal(ReciteAnalyzeResponse.serializer(), finalResponse))
                    send("done", SSE_DONE_DATA)
                } catch (ex: CancellationException) {
                    deltaChannel.close()
                } catch (ex: AppException) {
                    deltaChannel.close()
                    runCatching { send("error", sseError(ex.errorCode.toString(), ex.message)); send("done", SSE_DONE_DATA) }
                } catch (ex: Throwable) {
                    deltaChannel.close()
                    runCatching { send("error", sseError("STREAM_ERROR", ex.message ?: "流式处理失败")); send("done", SSE_DONE_DATA) }
                }
            }
        }
    }
}
