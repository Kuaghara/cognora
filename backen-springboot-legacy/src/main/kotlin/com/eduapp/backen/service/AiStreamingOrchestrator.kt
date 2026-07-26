package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.integration.ai.AiStreamingGateway
import com.eduapp.backen.integration.ai.AiStreamingRequest
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.CancellationException

/** 流式分析编排器，协调规则引擎草稿与AI流式输出合并，提供拍题和背诵的SSE流式接口。 */
@Service
class AiStreamingOrchestrator(
    private val assistantService: AssistantService,
    private val analyzeService: AnalyzeService,
    private val aiStreamingGateway: AiStreamingGateway,
    private val deepSeekProperties: DeepSeekProperties
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 流式执行AI助学对话，分阶段推送进度。
    fun streamAssistant(
        request: AssistantChatRequest,
        onProgress: (stage: String, message: String, percent: Int) -> Unit,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ): AssistantChatResponse {
        ensureNotCancelled(isCancelled)
        onProgress("prepare_context", "正在整理学习上下文", 8)
        onProgress("generate_reply", "正在生成助学回复", 45)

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

    // 流式拍题判题，先规则草稿再AI流式讲解。
    fun streamPhoto(
        request: PhotoAnalyzeRequest,
        onProgress: (stage: String, message: String, percent: Int) -> Unit,
        onDelta: (field: String, text: String) -> Unit,
        isCancelled: () -> Boolean
    ) = analyzeService.run {
        ensureNotCancelled(isCancelled)
        onProgress("judge_photo", "正在判题与生成结构化结果", 20)
        val draft = analyzePhotoForStream(request)
        ensureNotCancelled(isCancelled)

        onProgress("generate_explanation", "正在结合已写答案生成讲解", 55)
        val aiResult = streamTextFromGateway(
            request = AiStreamingRequest(
                systemPrompt = PHOTO_SYSTEM_PROMPT,
                userPrompt = buildPhotoExplanationPrompt(
                    questionText = request.questionText,
                    writtenAnswer = request.ocrText,
                    standardAnswer = draft.standardAnswer ?: "暂无",
                    draftExplanation = draft.explanation,
                    score = draft.score,
                    errorType = draft.errorType,
                    knowledgeTags = draft.knowledgeTags
                ),
                model = deepSeekProperties.streamModel.ifBlank { deepSeekProperties.judgeModel },
                thinkingEnabled = deepSeekProperties.streamThinkingEnabled,
                includeReasoning = deepSeekProperties.streamExposeReasoning
            ),
            onDelta = onDelta,
            field = "explanation",
            isCancelled = isCancelled
        )

        val finalExplanation = mergePhotoFinalExplanation(
            draftExplanation = draft.explanation,
            streamedExplanation = aiResult.content
        )
        val finalResponse = draft.copy(
            explanation = finalExplanation,
            analysis = finalExplanation
        )

        ensureNotCancelled(isCancelled)
        persistPhotoResult(request, finalResponse)
        onProgress("completed", "判题已完成", 95)
        log.info(
            "photo_stream_metrics requestId={} userId={} firstDeltaMs={} totalMs={} retryCount={}",
            RequestIdContext.get(),
            request.userId,
            aiResult.firstDeltaMs ?: -1,
            aiResult.totalMs,
            aiResult.retryCount
        )
        finalResponse
    }

    // 流式背诵分析，先规则比对再AI流式建议。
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

        onProgress("generate_suggestion", "正在生成背诵建议", 60)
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

            请给出一句中文建议，20 到 80 字，直接可执行。
        """.trimIndent()
    }

    private fun ensureNotCancelled(isCancelled: () -> Boolean) {
        if (isCancelled()) throw CancellationException("client disconnected")
    }

    private fun elapsedMs(startNanos: Long): Long = (System.nanoTime() - startNanos) / 1_000_000

    companion object {
        private const val PHOTO_SYSTEM_PROMPT =
            "你是学习题目讲解助手。请基于学生已写答案和已有判题结论生成讲解，只输出正文，不要 Markdown。"
        private const val RECITE_SYSTEM_PROMPT =
            "你是背诵辅导老师。请根据漏读和错读情况给出简短建议，只输出正文，不要 Markdown。"
    }
}

internal fun buildPhotoExplanationPrompt(
    questionText: String,
    writtenAnswer: String,
    standardAnswer: String,
    draftExplanation: String,
    score: Int,
    errorType: String,
    knowledgeTags: List<String>
): String {
    return """
        题目：$questionText
        学生已写答案：$writtenAnswer
        参考答案：$standardAnswer
        判题结果：score=$score, errorType=$errorType
        知识点：${knowledgeTags.joinToString("、")}
        已有判题结论：$draftExplanation

        请在已有判题结论基础上，生成一段更自然的中文讲解。
        要求：
        1. 必须围绕学生已写答案指出问题或正确之处；
        2. 不要脱离已有判题结论重新编造；
        3. 不要只重复参考答案；
        4. 输出 80 到 180 字的讲解正文。
    """.trimIndent()
}

internal fun mergePhotoFinalExplanation(
    draftExplanation: String,
    streamedExplanation: String
): String {
    val draft = draftExplanation.trim()
    val streamed = streamedExplanation.trim()
    if (draft.isBlank()) return streamed
    if (streamed.isBlank()) return draft
    if (streamed == draft) return draft
    if (draft.contains(streamed)) return draft
    if (streamed.contains(draft)) return streamed
    return buildString {
        append(draft)
        append("\n\n补充讲解：")
        append(streamed)
    }
}
