package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.exception.AppException
import com.eduapp.backen.service.AiStreamingOrchestrator
import com.eduapp.backen.service.AssistantService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.util.RequestIdContext
import com.eduapp.backen.util.SseEventSender
import jakarta.validation.Valid
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.OffsetDateTime
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

@RestController
@RequestMapping("/api/assistant")
class AssistantController(
    private val assistantService: AssistantService,
    private val requestAccessValidator: RequestAccessValidator,
    private val aiStreamingOrchestrator: AiStreamingOrchestrator,
    @Qualifier("sseTaskExecutor")
    private val sseTaskExecutor: Executor
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @GetMapping("/history")
    fun history(
        @RequestParam("userId") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<AssistantHistoryItemResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(assistantService.getHistory(userId))
    }

    @PostMapping("/chat")
    fun chat(
        @Valid @RequestBody request: AssistantChatRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<AssistantChatResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(assistantService.chat(request))
    }

    @PostMapping(
        value = ["/chat/stream"],
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = ["text/event-stream;charset=UTF-8", MediaType.APPLICATION_JSON_VALUE]
    )
    fun chatStream(
        @Valid @RequestBody request: AssistantChatRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): SseEmitter {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)

        val emitter = SseEmitter(0L)
        val cancelled = AtomicBoolean(false)
        val eventCount = AtomicInteger(0)
        val deltaSeq = AtomicLong(0)
        val startNanos = System.nanoTime()
        val requestId = RequestIdContext.get()

        emitter.onCompletion { cancelled.set(true) }
        emitter.onTimeout { cancelled.set(true); emitter.complete() }
        emitter.onError { cancelled.set(true) }

        CompletableFuture.runAsync({
            RequestIdContext.set(requestId)
            MDC.put("requestId", requestId)
            try {
                SseEventSender.sendMeta(
                    emitter = emitter,
                    requestId = requestId,
                    module = "assistant",
                    ts = OffsetDateTime.now().toString()
                )
                eventCount.incrementAndGet()

                val result = aiStreamingOrchestrator.streamAssistant(
                    request = request,
                    onProgress = { stage, message, percent ->
                        if (cancelled.get()) throw CancellationException("client disconnected")
                        SseEventSender.sendProgress(emitter, stage, message, percent)
                        eventCount.incrementAndGet()
                    },
                    onDelta = { field, text ->
                        if (cancelled.get()) throw CancellationException("client disconnected")
                        SseEventSender.sendDelta(
                            emitter = emitter,
                            field = field,
                            text = text,
                            seq = deltaSeq.incrementAndGet()
                        )
                        eventCount.incrementAndGet()
                    },
                    isCancelled = { cancelled.get() }
                )

                if (!cancelled.get()) {
                    // 若上游未产生增量，补发一次 delta，避免前端无内容可渲染。
                    if (eventCount.get() <= 1 && result.reply.isNotBlank()) {
                        SseEventSender.sendDelta(
                            emitter = emitter,
                            field = "content",
                            text = result.reply,
                            seq = deltaSeq.incrementAndGet()
                        )
                        eventCount.incrementAndGet()
                    }
                    SseEventSender.sendFinal(emitter, result)
                    eventCount.incrementAndGet()
                    SseEventSender.sendDone(emitter)
                    eventCount.incrementAndGet()
                    emitter.complete()
                }

                log.info(
                    "assistant_stream requestId={} userId={} eventCount={} durationMs={} fromFallback={} status=done",
                    requestId,
                    request.userId,
                    eventCount.get(),
                    (System.nanoTime() - startNanos) / 1_000_000,
                    result.fromFallback
                )
            } catch (ex: Exception) {
                val disconnected = cancelled.get() || ex is CancellationException
                if (!disconnected) {
                    runCatching {
                        val code = if (ex is AppException) ex.errorCode.toString() else "STREAM_ERROR"
                        val message = ex.message ?: "流式响应失败，请稍后重试"
                        SseEventSender.sendError(emitter, code, message)
                        eventCount.incrementAndGet()
                        SseEventSender.sendDone(emitter)
                        eventCount.incrementAndGet()
                    }
                    emitter.complete()
                }

                log.warn(
                    "assistant_stream requestId={} userId={} eventCount={} durationMs={} status=error exceptionType={}",
                    requestId,
                    request.userId,
                    eventCount.get(),
                    (System.nanoTime() - startNanos) / 1_000_000,
                    ex.javaClass.simpleName
                )
            } finally {
                MDC.remove("requestId")
                RequestIdContext.clear()
            }
        }, sseTaskExecutor)

        return emitter
    }
}

