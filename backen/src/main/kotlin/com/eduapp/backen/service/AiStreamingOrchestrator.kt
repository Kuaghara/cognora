package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingRequest
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.CancellationException

@Service
class AiStreamingOrchestrator(
    private val assistantService: AssistantService,
    private val analyzeService: AnalyzeService,
    private val aiStreamingGateway: AiStreamingGateway,
    private val deepSeekProperties: DeepSeekProperties
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun streamAssistant(
        request: AssistantChatRequest,
        onProgress: (stage: String, message: String, percent: Int) -> Unit,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ): AssistantChatResponse {
        ensureNotCancelled(isCancelled)
        onProgress("prepare_context", "正在整理学习上下文", 8)
        onProgress("generate_reply", "正在生成助教回复", 45)

        val startNanos = System.nanoTime()
        val result = assistantService.chatStream(
            request = request,
            onDelta = onDelta,
            isCancelled = isCancelled
        )

        ensureNotCancelled(isCancelled)
        onProgress("completed", "回复已生成", 95)
        log.info(
            "assistant_stream_metrics requestId={} userId={} totalMs={} fromFallback={}",
            RequestIdContext.get(),
            request.userId,
            elapsedMs(startNanos),
            result.fromFallback
        )
        return result
    }

    fun streamPhoto(
        request: PhotoAnalyzeRequest,
        onProgress: (stage: String, message: String, percent: Int) -> Unit,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ): PhotoAnalyzeResponse {
        ensureNotCancelled(isCancelled)
        onProgress("judge_photo", "正在判题与生成结构化结果", 20)
        val draft = analyzeService.analyzePhotoForStream(request)
        ensureNotCancelled(isCancelled)

        onProgress("generate_explanation", "正在生成讲解（流式）", 55)
        val aiResult = streamTextFromGateway(
            request = AiStreamingRequest(
                systemPrompt = PHOTO_SYSTEM_PROMPT,
                userPrompt = buildPhotoUserPrompt(request, draft),
                model = deepSeekProperties.streamModel.ifBlank { deepSeekProperties.judgeModel },
                thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                includeReasoning = deepSeekProperties.streamExposeReasoning
            ),
            onDelta = onDelta,
            field = "explanation",
            isCancelled = isCancelled
        )

        val finalExplanation = aiResult.content.trim().ifBlank { draft.explanation }
        val finalResponse = draft.copy(
            explanation = finalExplanation,
            analysis = finalExplanation
        )

        ensureNotCancelled(isCancelled)
        analyzeService.persistPhotoResult(request, finalResponse)
        onProgress("completed", "判题已完成", 95)
        log.info(
            "photo_stream_metrics requestId={} userId={} firstDeltaMs={} totalMs={} retryCount={}",
            RequestIdContext.get(),
            request.userId,
            aiResult.firstDeltaMs ?: -1,
            aiResult.totalMs,
            aiResult.retryCount
        )
        return finalResponse
    }

    fun streamRecite(
        request: ReciteAnalyzeRequest,
        onProgress: (stage: String, message: String, percent: Int) -> Unit,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ): ReciteAnalyzeResponse {
        ensureNotCancelled(isCancelled)
        onProgress("compare_text", "正在比对原文与识别文本", 22)
        val draft = analyzeService.buildReciteDraft(request)
        ensureNotCancelled(isCancelled)

        onProgress("generate_suggestion", "正在生成背诵建议（流式）", 60)
        val aiResult = streamTextFromGateway(
            request = AiStreamingRequest(
                systemPrompt = RECITE_SYSTEM_PROMPT,
                userPrompt = buildReciteUserPrompt(request, draft),
                model = deepSeekProperties.streamModel.ifBlank { deepSeekProperties.judgeModel },
                thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                includeReasoning = deepSeekProperties.streamExposeReasoning
            ),
            onDelta = onDelta,
            field = "suggestion",
            isCancelled = isCancelled
        )

        val finalSuggestion = aiResult.content.trim().ifBlank { draft.suggestion }
        val finalResponse = draft.copy(suggestion = finalSuggestion)

        ensureNotCancelled(isCancelled)
        analyzeService.persistReciteResult(request, finalResponse)
        onProgress("completed", "背诵分析已完成", 95)
        log.info(
            "recite_stream_metrics requestId={} userId={} firstDeltaMs={} totalMs={} retryCount={}",
            RequestIdContext.get(),
            request.userId,
            aiResult.firstDeltaMs ?: -1,
            aiResult.totalMs,
            aiResult.retryCount
        )
        return finalResponse
    }

    private fun streamTextFromGateway(
        request: AiStreamingRequest,
        onDelta: (field: String, text: String) -> Unit,
        field: String,
        isCancelled: () -> Boolean
    ) = aiStreamingGateway.streamText(
        request = request,
        onChunk = { chunk ->
            ensureNotCancelled(isCancelled)
            chunk.content?.takeIf { it.isNotBlank() }?.let { onDelta(field, it) }
            if (deepSeekProperties.streamExposeReasoning) {
                chunk.reasoning?.takeIf { it.isNotBlank() }?.let { onDelta("reasoning", it) }
            }
        },
        isCancelled = isCancelled
    )

    private fun buildPhotoUserPrompt(
        request: PhotoAnalyzeRequest,
        draft: PhotoAnalyzeResponse
    ): String {
        return """
            题目：${request.questionText}
            学生作答：${request.ocrText}
            标准答案：${draft.standardAnswer ?: "暂无"}
            判题结论：isCorrect=${draft.isCorrect}, score=${draft.score}, errorType=${draft.errorType}
            知识点：${draft.knowledgeTags.joinToString("、")}

            请输出适合中小学生的讲解正文，80~220字，避免重复。
        """.trimIndent()
    }

    private fun buildReciteUserPrompt(
        request: ReciteAnalyzeRequest,
        draft: ReciteAnalyzeResponse
    ): String {
        val missing = if (draft.missingWords.isEmpty()) "无" else draft.missingWords.joinToString("、")
        val wrong = if (draft.wrongWords.isEmpty()) "无" else draft.wrongWords.joinToString("、")
        return """
            原文：${request.standardText}
            识别文本：${request.asrText}
            准确率：${draft.accuracy}
            漏读词：$missing
            错读词：$wrong

            请给出一句中文建议，20~80字，直接可执行。
        """.trimIndent()
    }

    private fun ensureNotCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("client disconnected")
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    companion object {
        private const val PHOTO_SYSTEM_PROMPT =
            "你是中小学学习助手。请根据判题结果生成讲解，只输出正文，不要 Markdown。"
        private const val RECITE_SYSTEM_PROMPT =
            "你是语文背诵老师。请根据漏读错读情况给出简短建议，只输出正文，不要 Markdown。"
    }
}

