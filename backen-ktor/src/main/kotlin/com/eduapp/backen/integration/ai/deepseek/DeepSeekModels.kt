package com.eduapp.backen.integration.ai.deepseek

import kotlinx.serialization.Serializable

/**
 * DeepSeek 聊天补全 API 的请求体模型。
 *
 * ## 职责
 * - 映射 DeepSeek 聊天补全请求的全部参数
 * - 支持流式/非流式、温度控制、输出格式规格、思考链开关
 */
@Serializable
data class DeepSeekRequest(
    val model: String,
    val messages: List<DeepSeekMessage>,
    val stream: Boolean = false,
    val temperature: Double? = null,
    val max_tokens: Int? = null,
    val response_format: DeepSeekResponseFormat? = null,
    val thinking: DeepSeekThinking? = null,
)

/** DeepSeek 思考链（reasoning）开关参数，用于启用模型的内部推理过程。 */
@Serializable
data class DeepSeekThinking(
    val type: String = "enabled",
)

/** DeepSeek 响应格式规格，用于指定输出结构（如 json_object）。 */
@Serializable
data class DeepSeekResponseFormat(
    val type: String,
)

/** DeepSeek 对话消息，包含角色（system/user/assistant）和文本内容。 */
@Serializable
data class DeepSeekMessage(
    val role: String,
    val content: String,
)

/** DeepSeek 聊天补全 API 的响应体，包含 choices 列表。 */
@Serializable
data class DeepSeekResponse(
    val choices: List<DeepSeekChoice> = emptyList(),
)

/** DeepSeek 响应中的一个选择项，包含模型回复的消息内容。 */
@Serializable
data class DeepSeekChoice(
    val message: DeepSeekMessageContent = DeepSeekMessageContent(),
)

/** DeepSeek 消息内容体，包含纯文本内容和可选的推理过程内容。 */
@Serializable
data class DeepSeekMessageContent(
    val content: String = "",
    val reasoning_content: String? = null,
)

/** DeepSeek API 调用错误类型枚举：超时、鉴权、网络、服务不可用、未知。 */
enum class DeepSeekErrorType {
    TIMEOUT,
    AUTH,
    NETWORK,
    SERVICE_UNAVAILABLE,
    UNKNOWN,
}

/**
 * DeepSeek 非流式 API 调用的返回结果，携带内容与元信息。
 *
 * ## 职责
 * - 包含回复内容、模型名、重试次数、耗时
 * - 携带错误类型和错误信息（调用失败时）
 * - 提供 isSuccess 便捷属性判断调用是否成功
 */
data class DeepSeekCallResult(
    val content: String?,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val errorType: DeepSeekErrorType? = null,
    val errorMessage: String? = null,
) {
    val isSuccess: Boolean
        get() = !content.isNullOrBlank()
}

/**
 * DeepSeek 流式响应的一个数据块。
 *
 * ## 职责
 * - 携带序列号和单次推送的文本内容
 * - 支持可选的推理过程内容分片
 */
data class DeepSeekStreamChunk(
    val seq: Long,
    val content: String? = null,
    val reasoningContent: String? = null,
)

/**
 * DeepSeek 流式调用的最终汇总结果。
 *
 * ## 职责
 * - 汇总完整文本内容和推理内容
 * - 记录模型名、重试次数、总耗时
 * - 记录首块延迟（用于监控流式 TTFB）
 */
data class DeepSeekTokenStreamResult(
    val content: String,
    val reasoningContent: String,
    val model: String,
    val retryCount: Int,
    val durationMs: Long,
    val firstDeltaMs: Long?,
)
