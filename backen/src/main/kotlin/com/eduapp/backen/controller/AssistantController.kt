package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.AssistantService
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.MDC
import org.slf4j.LoggerFactory
import jakarta.validation.Valid
import org.springframework.http.MediaType
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RestController
@RequestMapping("/api/assistant")
class AssistantController(
    private val assistantService: AssistantService,
    private val requestAccessValidator: RequestAccessValidator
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

    @PostMapping(value = ["/chat/stream"])
    fun chatStream(
        @Valid @RequestBody request: AssistantChatRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): SseEmitter {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)

        val emitter = SseEmitter(0L)
        val cancelled = AtomicBoolean(false)
        val eventCount = AtomicInteger(0)
        val startNanos = System.nanoTime()
        val requestId = RequestIdContext.get()

        emitter.onCompletion { cancelled.set(true) }
        emitter.onTimeout { cancelled.set(true); emitter.complete() }
        emitter.onError { cancelled.set(true) }

        CompletableFuture.runAsync {
            RequestIdContext.set(requestId)
            MDC.put("requestId", requestId)
            try {
                val result = assistantService.chatStream(
                    request = request,
                    onDelta = { delta ->
                        if (cancelled.get()) throw CancellationException("client disconnected")
                        emitter.send(
                            SseEmitter.event()
                                .name("delta")
                                .data(mapOf("delta" to delta), MediaType.APPLICATION_JSON)
                        )
                        eventCount.incrementAndGet()
                    },
                    isCancelled = { cancelled.get() }
                )

                if (!cancelled.get()) {
                    // 若上游未产生任何增量，补发一次 delta，确保前端至少收到一段正文。
                    if (eventCount.get() == 0 && result.reply.isNotBlank()) {
                        emitter.send(
                            SseEmitter.event()
                                .name("delta")
                                .data(mapOf("delta" to result.reply), MediaType.APPLICATION_JSON)
                        )
                        eventCount.incrementAndGet()
                    }
                    emitter.send(
                        SseEmitter.event()
                            .name("done")
                            .data(result, MediaType.APPLICATION_JSON)
                    )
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
                        emitter.send(
                            SseEmitter.event()
                                .name("error")
                                .data(mapOf("message" to (ex.message ?: "流式响应失败")), MediaType.APPLICATION_JSON)
                        )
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
        }

        return emitter
    }
}
