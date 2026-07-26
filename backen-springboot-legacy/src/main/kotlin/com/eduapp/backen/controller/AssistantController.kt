package com.eduapp.backen.controller

import com.eduapp.backen.ai.orchestration.StreamEnvelopeEvent
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.AssistantHistoryItemResponse
import com.eduapp.backen.exception.AppException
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
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** AI 助手控制器，提供对话历史查询、同步聊天及SSE流式多Agent协作接口。*/
@RestController
@RequestMapping("/api/assistant")
class AssistantController(
    private val assistantService: AssistantService,
    private val requestAccessValidator: RequestAccessValidator,
    @Qualifier("sseTaskExecutor")
    private val sseTaskExecutor: Executor
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 查询助手对话历史（最近10条）
    @GetMapping("/history")
    fun history(
        @RequestParam("userId") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<List<AssistantHistoryItemResponse>> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(assistantService.getHistory(userId))
    }

    // 同步AI助手对话（4角色多Agent协作）
    @PostMapping("/chat")
    fun chat(
        @Valid @RequestBody request: AssistantChatRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<AssistantChatResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(assistantService.chat(request))
    }

    // SSE流式AI助手对话（事件驱动协议：start/stage/delta/error/done，含降级兼容）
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
        val eventSeq = AtomicLong(0)
        val hasDelta = AtomicBoolean(false)
        val startNanos = System.nanoTime()
        val requestId = RequestIdContext.get()

        emitter.onCompletion { cancelled.set(true) }
        emitter.onTimeout { cancelled.set(true); emitter.complete() }
        emitter.onError { cancelled.set(true) }

        CompletableFuture.runAsync({
            RequestIdContext.set(requestId)
            MDC.put("requestId", requestId)
            try {
                val result = assistantService.chatStreamWithEnvelope(
                    request = request,
                    emit = { event ->
                        if (cancelled.get()) throw CancellationException("client disconnected")
                        eventSeq.set(maxOf(eventSeq.get(), event.seq))
                        if (event.eventName == "delta") hasDelta.set(true)
                        SseEventSender.sendEnvelopeEvent(
                            emitter = emitter,
                            eventName = event.eventName,
                            data = event.toDataMap()
                        )
                        eventCount.incrementAndGet()
                    },
                    isCancelled = { cancelled.get() }
                )

                if (!cancelled.get()) {
                    // 兼容旧前端：若上游未发送增量事件，则补发一条内容增量事件。
                    if (!hasDelta.get() && result.reply.isNotBlank()) {
                        val deltaEvent = StreamEnvelopeEvent.delta(
                            seq = eventSeq.incrementAndGet(),
                            stage = "answer",
                            delta = result.reply,
                            payload = mapOf(
                                "field" to "content",
                                "text" to result.reply
                            )
                        )
                        SseEventSender.sendEnvelopeEvent(
                            emitter = emitter,
                            eventName = deltaEvent.eventName,
                            data = deltaEvent.toDataMap()
                        )
                        eventCount.incrementAndGet()
                    }

                    log.info(
                        "assistant_stream_done requestId={} userId={} actionTypes={} actionCount={} fromFallback={}",
                        requestId,
                        request.userId,
                        result.actions.joinToString(",") { it.type },
                        result.actions.size,
                        result.fromFallback
                    )
                    val doneEvent = StreamEnvelopeEvent.done(
                        seq = eventSeq.incrementAndGet(),
                        payload = result
                    )
                    SseEventSender.sendEnvelopeEvent(
                        emitter = emitter,
                        eventName = doneEvent.eventName,
                        data = doneEvent.toDataMap()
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
                val disconnected = cancelled.get() || isClientDisconnect(ex)
                if (!disconnected) {
                    runCatching {
                        val code = if (ex is AppException) ex.errorCode.toString() else "STREAM_ERROR"
                        val message = ex.message ?: "流式响应失败，请稍后重试"
                        val errorEvent = StreamEnvelopeEvent.error(
                            seq = eventSeq.incrementAndGet(),
                            code = code,
                            message = message,
                            payload = mapOf(
                                "requestId" to requestId,
                                "userId" to request.userId
                            )
                        )
                        SseEventSender.sendEnvelopeEvent(
                            emitter = emitter,
                            eventName = errorEvent.eventName,
                            data = errorEvent.toDataMap()
                        )
                        eventCount.incrementAndGet()

                        val errorResult = AssistantChatResponse(
                            reply = "",
                            fromFallback = true,
                            actions = assistantService.inferActionsForMessage(request.message),
                            agentsTrace = listOf(
                                com.eduapp.backen.dto.response.AssistantAgentTrace(
                                    agent = "Coordinator",
                                    status = "FAILED",
                                    message = message
                                )
                            )
                        )
                        log.info(
                            "assistant_stream_done requestId={} userId={} actionTypes={} actionCount={} fromFallback={}",
                            requestId,
                            request.userId,
                            errorResult.actions.joinToString(",") { it.type },
                            errorResult.actions.size,
                            errorResult.fromFallback
                        )
                        val doneEvent = StreamEnvelopeEvent.done(
                            seq = eventSeq.incrementAndGet(),
                            payload = errorResult
                        )
                        SseEventSender.sendEnvelopeEvent(
                            emitter = emitter,
                            eventName = doneEvent.eventName,
                            data = doneEvent.toDataMap()
                        )
                        eventCount.incrementAndGet()
                    }
                    emitter.complete()
                } else {
                    cancelled.set(true)
                    runCatching { emitter.complete() }
                }

                if (disconnected) {
                    log.info(
                        "assistant_stream requestId={} userId={} eventCount={} durationMs={} status=client_disconnected exceptionType={}",
                        requestId,
                        request.userId,
                        eventCount.get(),
                        (System.nanoTime() - startNanos) / 1_000_000,
                        ex.javaClass.simpleName
                    )
                } else {
                    log.warn(
                        "assistant_stream requestId={} userId={} eventCount={} durationMs={} status=error exceptionType={}",
                        requestId,
                        request.userId,
                        eventCount.get(),
                        (System.nanoTime() - startNanos) / 1_000_000,
                        ex.javaClass.simpleName
                    )
                }
            } finally {
                MDC.remove("requestId")
                RequestIdContext.clear()
            }
        }, sseTaskExecutor)

        return emitter
    }

    private fun isClientDisconnect(error: Throwable): Boolean {
        var current: Throwable? = error
        while (current != null) {
            if (current is CancellationException) return true
            val typeName = current.javaClass.name
            if (
                typeName.contains("AsyncRequestNotUsableException") ||
                typeName.contains("ClientAbortException")
            ) {
                return true
            }
            val message = current.message.orEmpty().lowercase()
            if (
                message.contains("connection reset by peer") ||
                message.contains("connection reset") ||
                message.contains("broken pipe") ||
                message.contains("client disconnected")
            ) {
                return true
            }
            current = current.cause
        }
        return false
    }
}
