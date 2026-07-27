package com.eduapp.backen.integration.ai.deepseek

import com.eduapp.backen.config.DeepSeekConfig
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.ReciteAdviceGateway
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.slf4j.LoggerFactory

/** 背诵建议网关：DeepSeek 生成一句改进建议，失败返回 null 由上层回退规则建议。 */
class DeepSeekReciteAdviceGateway(
    private val json: JsonCompletionPort,
    private val config: DeepSeekConfig,
) : ReciteAdviceGateway {
    private val log = LoggerFactory.getLogger(javaClass)
    private val parser = Json { ignoreUnknownKeys = true }

    /** 调用 DeepSeek 生成一句改进建议；失败返回 null 由上层回退规则建议。 */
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

    private fun normalizeJson(raw: String): String? {
        val trimmed = raw.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
        val start = trimmed.indexOf('{')
        val end = trimmed.lastIndexOf('}')
        return if (start >= 0 && end > start) trimmed.substring(start, end + 1) else trimmed.takeIf { it.startsWith("{") }
    }
}
