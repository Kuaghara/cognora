package com.eduapp.backen.service

import com.eduapp.backen.config.DeepSeekProperties
import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.request.AssistantHistoryItemRequest
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.integration.deepseek.DeepSeekClient
import com.eduapp.backen.integration.deepseek.DeepSeekMessage
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.repository.WrongBookRepository
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class AssistantService(
    private val userRepository: UserRepository,
    private val deepSeekClient: DeepSeekClient,
    private val deepSeekProperties: DeepSeekProperties,
    private val wrongBookRepository: WrongBookRepository,
    private val recommendationRepository: RecommendationRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun chat(request: AssistantChatRequest): AssistantChatResponse {
        userRepository.ensureUser(request.userId)

        val sanitizedMessage = request.message.trim().take(800)
        if (sanitizedMessage.isBlank()) {
            return AssistantChatResponse(reply = unavailableReply(), fromFallback = true)
        }

        if (deepSeekProperties.apiKey.isBlank()) {
            return AssistantChatResponse(reply = unavailableReply(), fromFallback = true)
        }

        val history = sanitizeHistory(request.history)
        val context = buildLearningContext(request.userId)
        val messages = buildMessages(history, sanitizedMessage, context)

        return runCatching {
            val reply = deepSeekClient.chatText(messages)
            val normalized = normalizeReply(reply)
            if (isLowQualityReply(normalized)) {
                AssistantChatResponse(reply = unavailableReply(), fromFallback = true)
            } else {
                AssistantChatResponse(reply = normalized, fromFallback = false)
            }
        }.onFailure {
            log.warn("助教对话调用失败", it)
        }.getOrElse {
            AssistantChatResponse(reply = unavailableReply(), fromFallback = true)
        }
    }

    private fun sanitizeHistory(history: List<AssistantHistoryItemRequest>): List<AssistantHistoryItemRequest> {
        return history
            .takeLast(10)
            .mapNotNull { item ->
                val role = item.role.trim().lowercase()
                val content = item.content.trim()
                if (content.isBlank()) return@mapNotNull null
                val normalizedRole = if (role == "assistant") "assistant" else "user"
                AssistantHistoryItemRequest(role = normalizedRole, content = content.take(700))
            }
    }

    private fun buildMessages(
        history: List<AssistantHistoryItemRequest>,
        message: String,
        context: String
    ): List<DeepSeekMessage> {
        val baseSystem = """
            你是中小学生学习助教，请用中文回答。
            回答必须具体、可执行，优先给步骤，不要空泛鼓励。
            若是学科题目：按“思路 -> 步骤 -> 结论 -> 易错点”组织。
            若信息不足：明确缺什么信息，并告诉学生下一步该补充什么。
            字数控制在120~320字。
        """.trimIndent()

        val messages = mutableListOf<DeepSeekMessage>()
        messages += DeepSeekMessage(role = "system", content = baseSystem)
        messages += DeepSeekMessage(role = "system", content = "学生学习背景：$context")

        history.forEach { item ->
            messages += DeepSeekMessage(role = item.role, content = item.content)
        }

        messages += DeepSeekMessage(role = "user", content = message)
        return messages
    }

    private fun buildLearningContext(userId: Long): String {
        val wrongRows = wrongBookRepository.findByUser(userId).take(5)
        val recRows = recommendationRepository.findByUser(userId).take(3)

        val wrongTags = wrongRows
            .groupingBy { it.knowledgeTag }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .take(3)
            .joinToString("、") { "${it.key}(${it.value})" }
            .ifBlank { "暂无" }

        val recentWrong = wrongRows
            .take(2)
            .joinToString("；") { "${it.knowledgeTag}: ${it.questionText.take(26)}" }
            .ifBlank { "暂无" }

        val recSummary = recRows
            .joinToString("；") { "${it.knowledgeTag}: ${it.questionText.take(26)}" }
            .ifBlank { "暂无" }

        return "高频错题标签=$wrongTags；最近错题=$recentWrong；当前推荐=$recSummary"
    }

    private fun normalizeReply(raw: String): String {
        return raw
            .removePrefix("```markdown")
            .removePrefix("```text")
            .removePrefix("```")
            .removeSuffix("```")
            .removePrefix("回复：")
            .removePrefix("回复:")
            .trim()
            .replace("\r", "")
            .take(520)
    }

    private fun isLowQualityReply(text: String): Boolean {
        if (text.isBlank() || text.length < 16) return true
        val badPatterns = listOf(
            "请稍后重试",
            "我无法回答",
            "作为AI",
            "无法提供",
            "不知道",
            "系统繁忙"
        )
        return badPatterns.any { text.contains(it, ignoreCase = true) }
    }

    private fun unavailableReply(): String {
        return "当前未获取到模型回复，请稍后重试。"
    }
}
