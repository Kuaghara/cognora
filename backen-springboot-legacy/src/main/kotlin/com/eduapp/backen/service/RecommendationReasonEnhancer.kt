package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.integration.koog.KoogChatClient
import com.fasterxml.jackson.annotation.JsonProperty
import com.fasterxml.jackson.databind.ObjectMapper
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

data class RecommendationReasonPayload(
    @field:JsonProperty("理由")
    val reason: String = ""
)

/**
 * 推荐理由增强器，调用Koog AI将规则生成的简单理由润色为不超过40字的中文自然语言。
 */
@Component
class RecommendationReasonEnhancer(
    private val koogChatClient: KoogChatClient,
    private val deepSeekProperties: DeepSeekProperties,
    private val objectMapper: ObjectMapper
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 调用Koog AI将基础推荐理由润色为自然语言，失败则回退到模板理由
    fun enhance(
        baseReason: String,
        knowledgeTag: String,
        errorCount: Int
    ): String {
        if (deepSeekProperties.apiKey.isBlank()) return baseReason

        return runCatching {
            val systemPrompt = "你是学习助手，只输出结构化结果，不要输出普通叙述文本。"
            val userPrompt = """
                知识点：$knowledgeTag
                错误次数：$errorCount
                基础推荐理由：$baseReason

                请润色为更自然、可执行的一句话，不超过40字。
                请按如下结构返回：
                {
                  "理由": "..."
                }
            """.trimIndent()

            val raw = koogChatClient.chatJson(systemPrompt, userPrompt)
            val payload = objectMapper.readValue(raw, RecommendationReasonPayload::class.java)
            payload.reason.takeIf { it.isNotBlank() } ?: baseReason
        }.onFailure {
            log.warn("推荐理由增强失败，已回退到模板理由", it)
        }.getOrDefault(baseReason)
    }
}
