package com.eduapp.backen.integration.ai.deepseek

import com.eduapp.backen.config.DeepSeekConfig
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.ReciteAdviceGateway
import com.eduapp.backen.integration.ai.StreamingCompletionPort
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory

/**
 * DeepSeek 背诵建议网关：生成一句改进建议，支持流式与非流式。
 *
 * ## 职责
 * - 非流式：调用 JSON 模式返回结构化建议，失败回退规则建议
 * - 流式：通过 DeepSeek 原生 token 级流式输出，实时推送增量回复
 */
class DeepSeekReciteAdviceGateway(
    private val json: JsonCompletionPort,
    private val stream: StreamingCompletionPort,
    private val config: DeepSeekConfig,
) : ReciteAdviceGateway {
    private val log = LoggerFactory.getLogger(javaClass)
    private val parser = Json { ignoreUnknownKeys = true }

    /** 非流式：调用 DeepSeek JSON 模式生成一句改进建议。失败返回 null，上层退化到规则建议。 */
    override fun enhanceRecite(standardText: String, asrText: String, missingWords: List<String>): String? {
        if (!config.enabled) return null
        val systemPrompt = "你是语文背诵老师，只输出 JSON。"
        val userPrompt = buildString {
            append("原文：").append(standardText).append('\n')
            append("语音转写：").append(asrText).append('\n')
            append("漏词：").append(missingWords.joinToString("、")).append('\n').append('\n')
            append("返回 JSON：\n")
            append("{\"suggestion\": \"给出1句改进建议，60字以内\"}")
        }
        return runCatching {
            val raw = json.chatJson(systemPrompt, userPrompt)
            val normalized = normalizeJson(raw) ?: return null
            val suggestion = parser.parseToJsonElement(normalized).jsonObject["suggestion"]
                ?.jsonPrimitive?.contentOrNull?.trim()
            suggestion?.takeIf { it.isNotBlank() }
        }.getOrElse {
            log.warn("recite_advice_failed: {}", it.message)
            null
        }
    }

    /**
     * 真流式背诵建议：通过 DeepSeek 原生 token 级流式输出，实时回调增量文本。
     *
     * @param onDelta 每收到一个文本 token 时回调，可用于 SSE 下发
     * @param isCancelled 客户端取消检测
     * @return 累积的完整文本；流式失败返回 null
     */
    fun streamReciteSuggestion(
        standardText: String, asrText: String, missingWords: List<String>,
        onDelta: (String) -> Unit, isCancelled: () -> Boolean = { false }
    ): String? {
        if (!config.enabled) return null
        val msg = buildString {
            append("原文：").append(standardText).append('\n')
            append("语音转写：").append(asrText).append('\n')
            append("漏词：").append(missingWords.joinToString("、")).append('\n').append('\n')
            append("给出1句改进建议，60字以内。不要 JSON，直接输出纯文本。")
        }
        val result = stream.streamText(
            model = config.judgeModel,
            messages = listOf(
                DeepSeekMessage("system", "你是语文背诵老师，给出简洁可行的背诵改进建议。"),
                DeepSeekMessage("user", msg)
            ),
            onChunk = { chunk -> chunk.content?.let { onDelta(it) } },
            isCancelled = isCancelled,
            thinkingEnabled = config.streamThinkingEnabled,
            includeReasoning = false
        )
        return result.content?.trim()?.takeUnless { it.isBlank() }
    }

    private fun normalizeJson(raw: String): String? {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed.takeIf { it.startsWith("{") }
    }
}
