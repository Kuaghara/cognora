package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.service.AnalyzeService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.MDC
import org.slf4j.LoggerFactory
import jakarta.validation.Valid
import org.springframework.http.MediaType
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

@RestController
@RequestMapping("/api/analyze")
class AnalyzeController(
    private val analyzeService: AnalyzeService,
    private val requestAccessValidator: RequestAccessValidator
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @PostMapping("/photo")
    fun analyzePhoto(
        @Valid @RequestBody request: PhotoAnalyzeRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<PhotoAnalyzeResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(analyzeService.analyzePhoto(request))
    }

    @PostMapping("/recite")
    fun analyzeRecite(
        @Valid @RequestBody request: ReciteAnalyzeRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<ReciteAnalyzeResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(analyzeService.analyzeRecite(request))
    }

    @PostMapping(value = ["/photo/stream"])
    fun analyzePhotoStream(
        @Valid @RequestBody request: PhotoAnalyzeRequest,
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
                val result = analyzeService.analyzePhotoStream(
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
                    emitter.send(
                        SseEmitter.event()
                            .name("done")
                            .data(result, MediaType.APPLICATION_JSON)
                    )
                    eventCount.incrementAndGet()
                    emitter.complete()
                }

                log.info(
                    "analyze_photo_stream requestId={} userId={} eventCount={} durationMs={} status=done",
                    requestId,
                    request.userId,
                    eventCount.get(),
                    (System.nanoTime() - startNanos) / 1_000_000
                )
            } catch (ex: Exception) {
                val disconnected = cancelled.get() || ex is CancellationException
                if (!disconnected) {
                    runCatching {
                        emitter.send(
                            SseEmitter.event()
                                .name("error")
                                .data(mapOf("message" to (ex.message ?: "流式判题失败")), MediaType.APPLICATION_JSON)
                        )
                        eventCount.incrementAndGet()
                    }
                    emitter.complete()
                }

                log.warn(
                    "analyze_photo_stream requestId={} userId={} eventCount={} durationMs={} status=error exceptionType={}",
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

