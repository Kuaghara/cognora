package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.PhotoAnalyzeRequest
import com.eduapp.backen.api.dto.PhotoAnalyzeResponse
import com.eduapp.backen.api.dto.ReciteAnalyzeRequest
import com.eduapp.backen.api.dto.ReciteAnalyzeResponse
import com.eduapp.backen.domain.exception.AppException
import com.eduapp.backen.domain.usecase.AnalyzeService
import com.eduapp.backen.plugin.RequestIdKey
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 拍照判题与背诵检查路由。
 *
 * ## 路由
 * - POST /api/analyze/photo — 同步拍照判题
 * - POST /api/analyze/recite — 同步背诵检查
 * - POST /api/analyze/photo/stream — SSE 流式拍照判题
 * - POST /api/analyze/recite/stream — SSE 流式背诵检查
 */
fun Route.analyzeRoutes() = route("/api/analyze") {
    // 同步拍照判题
    post("/photo") {
        val r = call.receive<PhotoAnalyzeRequest>()
        val resp = withContext(Dispatchers.IO) {
            call.di<AnalyzeService>().analyzePhoto(r.userId, r.questionText, r.ocrText, r.standardAnswer, persist = true)
        }
        call.respondOk(resp)
    }

    // 同步背诵检查
    post("/recite") {
        val r = call.receive<ReciteAnalyzeRequest>()
        val resp = withContext(Dispatchers.IO) {
            call.di<AnalyzeService>().analyzeRecite(r.userId, r.standardText, r.asrText, persist = true)
        }
        call.respondOk(resp)
    }

    // SSE 流式拍照判题
    post("/photo/stream") {
        val r = call.receive<PhotoAnalyzeRequest>()
        val requestId = call.attributes.getOrNull(RequestIdKey) ?: "N/A"
        val service = call.di<AnalyzeService>()
        call.respondSse {
            streamAnalyze(
                requestId = requestId,
                module = "photo",
                explanationField = "explanation",
                compute = { service.analyzePhoto(r.userId, r.questionText, r.ocrText, r.standardAnswer, persist = true) },
                explanationOf = { it.explanation },
                finalOf = { sseFinal(PhotoAnalyzeResponse.serializer(), it) },
            )
        }
    }

    // SSE 流式背诵检查
    post("/recite/stream") {
        val r = call.receive<ReciteAnalyzeRequest>()
        val requestId = call.attributes.getOrNull(RequestIdKey) ?: "N/A"
        val service = call.di<AnalyzeService>()
        call.respondSse {
            streamAnalyze(
                requestId = requestId,
                module = "recite",
                explanationField = "suggestion",
                compute = { service.analyzeRecite(r.userId, r.standardText, r.asrText, persist = true) },
                explanationOf = { it.suggestion },
                finalOf = { sseFinal(ReciteAnalyzeResponse.serializer(), it) },
            )
        }
    }
}

/**
 * 通用流式分析骨架：meta → progress → 计算(真实 AI) → 增量下发讲解 → final → done。
 * 计算为阻塞式 AI 调用，放到 IO 线程执行。
 */
private suspend fun <T> SseSession.streamAnalyze(
    requestId: String,
    module: String,
    explanationField: String,
    compute: suspend () -> T,
    explanationOf: (T) -> String,
    finalOf: (T) -> String,
) {
    try {
        send("meta", sseMeta(requestId, module))
        send("progress", sseProgress(if (module == "recite") "compare_text" else "judge_photo", "正在分析", 20))
        val result = withContext(Dispatchers.IO) { compute() }
        send("progress", sseProgress("generate", "正在生成讲解", 55))
        var seq = 0L
        explanationOf(result).chunked(14).forEach { part ->
            if (!cancelled.get()) send("delta", sseDelta(explanationField, part, ++seq, "generate"))
        }
        send("progress", sseProgress("completed", "分析已完成", 95))
        send("final", finalOf(result))
        send("done", SSE_DONE_DATA)
    } catch (ex: CancellationException) {
        // 客户端断开，静默结束
    } catch (ex: AppException) {
        runCatching {
            send("error", sseError(ex.errorCode.toString(), ex.message))
            send("done", SSE_DONE_DATA)
        }
    } catch (ex: Throwable) {
        runCatching {
            send("error", sseError("STREAM_ERROR", ex.message ?: "流式处理失败，请稍后重试"))
            send("done", SSE_DONE_DATA)
        }
    }
}
