package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.exception.AppException
import com.eduapp.backen.service.AiStreamingOrchestrator
import com.eduapp.backen.service.AnalyzeService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.util.RequestIdContext
import com.eduapp.backen.util.SseEventSender
import jakarta.validation.Valid
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.OffsetDateTime
import java.util.concurrent.CancellationException
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** 分析控制器，提供拍题判题、背诵检查的同步及SSE流式接口。*/
@RestController
@RequestMapping("/api/analyze")
class AnalyzeController(
    private val analyzeService: AnalyzeService,
    private val requestAccessValidator: RequestAccessValidator,
    private val aiStreamingOrchestrator: AiStreamingOrchestrator,
    @Qualifier("sseTaskExecutor")
    private val sseTaskExecutor: Executor
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 同步拍题判题（4级策略级联：AI对比→AI直判→AI推答→规则引擎）
    @PostMapping("/photo")
    fun analyzePhoto(
        @Valid @RequestBody request: PhotoAnalyzeRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<PhotoAnalyzeResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(analyzeService.analyzePhoto(request))
    }

    // 同步背诵检查（LCS相似度比对+AI增强建议）
    @PostMapping("/recite")
    fun analyzeRecite(
        @Valid @RequestBody request: ReciteAnalyzeRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<ReciteAnalyzeResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(analyzeService.analyzeRecite(request))
    }

    // SSE流式拍题判题（先出规则草稿，再流式补充AI分析）
    @PostMapping(
        value = ["/photo/stream"],
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = ["text/event-stream;charset=UTF-8", MediaType.APPLICATION_JSON_VALUE]
    )
    fun analyzePhotoStream(
        @Valid @RequestBody request: PhotoAnalyzeRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): SseEmitter {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return runStream(
            module = "photo",
            userId = request.userId,
            runner = { cancelled, eventCount, deltaSeq, emitter ->
                val result = aiStreamingOrchestrator.streamPhoto(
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
                SseEventSender.sendFinal(emitter, result)
                eventCount.incrementAndGet()
            }
        )
    }

    // SSE流式背诵检查（规则检查+流式AI建议）
    @PostMapping(
        value = ["/recite/stream"],
        consumes = [MediaType.APPLICATION_JSON_VALUE],
        produces = ["text/event-stream;charset=UTF-8", MediaType.APPLICATION_JSON_VALUE]
    )
    fun analyzeReciteStream(
        @Valid @RequestBody request: ReciteAnalyzeRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): SseEmitter {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return runStream(
            module = "recite",
            userId = request.userId,
            runner = { cancelled, eventCount, deltaSeq, emitter ->
                val result = aiStreamingOrchestrator.streamRecite(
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
                SseEventSender.sendFinal(emitter, result)
                eventCount.incrementAndGet()
            }
        )
    }

    private fun runStream(
        module: String,
        userId: Long,
        runner: (
            cancelled: AtomicBoolean,
            eventCount: AtomicInteger,
            deltaSeq: AtomicLong,
            emitter: SseEmitter
        ) -> Unit
    ): SseEmitter {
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
                    module = module,
                    ts = OffsetDateTime.now().toString()
                )
                eventCount.incrementAndGet()

                runner(cancelled, eventCount, deltaSeq, emitter)

                if (!cancelled.get()) {
                    SseEventSender.sendDone(emitter)
                    eventCount.incrementAndGet()
                    emitter.complete()
                }

                log.info(
                    "analyze_{}_stream requestId={} userId={} eventCount={} durationMs={} status=done",
                    module,
                    requestId,
                    userId,
                    eventCount.get(),
                    (System.nanoTime() - startNanos) / 1_000_000
                )
            } catch (ex: Exception) {
                val disconnected = cancelled.get() || ex is CancellationException
                if (!disconnected) {
                    runCatching {
                        val code = if (ex is AppException) ex.errorCode.toString() else "STREAM_ERROR"
                        val message = ex.message ?: "流式处理失败，请稍后重试"
                        SseEventSender.sendError(emitter, code, message)
                        eventCount.incrementAndGet()
                        SseEventSender.sendDone(emitter)
                        eventCount.incrementAndGet()
                    }
                    emitter.complete()
                }

                log.warn(
                    "analyze_{}_stream requestId={} userId={} eventCount={} durationMs={} status=error exceptionType={}",
                    module,
                    requestId,
                    userId,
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

