package com.eduapp.backen.integration.ai

import com.eduapp.backen.integration.ai.deepseek.DeepSeekCallResult
import com.eduapp.backen.integration.ai.deepseek.DeepSeekMessage
import com.eduapp.backen.integration.ai.deepseek.DeepSeekStreamChunk
import com.eduapp.backen.integration.ai.deepseek.DeepSeekTokenStreamResult

/**
 * AI 文本对话补全端口：提供非流式和流式文本聊天补全功能。
 *
 * ## 职责
 * - 执行非流式对话，返回完整文本
 * - 执行流式对话，逐段回调文本增量
 * - 携带元信息（模型名、耗时、错误类型等）返回调用结果
 */
interface ChatCompletionPort {
    /**
     * 发送消息列表，返回纯文本回复。
     * @param messages 对话消息列表
     * @return AI 回复文本
     */
    fun chatText(messages: List<DeepSeekMessage>): String

    /**
     * 发送消息列表，返回带元信息的调用结果，支持模型覆盖。
     * @param messages 对话消息列表
     * @param modelOverride 可选模型名覆盖
     * @return 包含内容/错误/耗时等元信息的调用结果
     */
    fun chatTextWithMeta(messages: List<DeepSeekMessage>, modelOverride: String? = null): DeepSeekCallResult

    /**
     * 流式对话，逐段回调增量文本，返回最终含元信息的调用结果。
     * @param messages 对话消息列表
     * @param onDelta 每段增量文本的回调
     * @param isCancelled 取消检测函数
     * @return 包含内容/错误/耗时等元信息的调用结果
     */
    fun chatTextStream(messages: List<DeepSeekMessage>, onDelta: (String) -> Unit, isCancelled: () -> Boolean): DeepSeekCallResult
}

/**
 * JSON 格式补全端口：要求 AI 输出结构化 JSON。
 *
 * ## 职责
 * - 提供 system + user prompt 形式的 JSON 调用入口
 * - 提供完整消息列表的 JSON 调用入口
 * - 提供携带模型名、超时等参数的元信息调用入口
 */
interface JsonCompletionPort {
    /**
     * 通过 system 和 user prompt 调用 AI，返回 JSON 字符串。
     * @param systemPrompt 系统提示词
     * @param userPrompt 用户提示词
     * @return AI 回复的 JSON 字符串
     */
    fun chatJson(systemPrompt: String, userPrompt: String): String

    /**
     * 发送完整消息列表，返回 JSON 字符串。
     * @param messages 对话消息列表
     * @return AI 回复的 JSON 字符串
     */
    fun chatJson(messages: List<DeepSeekMessage>): String

    /**
     * 发送消息列表，支持指定模型名和超时时间，返回带元信息的调用结果。
     * @param messages 对话消息列表
     * @param model 模型名
     * @param requestTimeoutMillis 可选请求超时毫秒数
     * @return 包含内容/错误/耗时等元信息的调用结果
     */
    fun chatJsonWithMeta(messages: List<DeepSeekMessage>, model: String, requestTimeoutMillis: Long? = null): DeepSeekCallResult
}

/**
 * 流式 Token 补全端口：逐 chunk 流式输出，支持推理内容分片。
 *
 * ## 职责
 * - 按 token 粒度流式返回 AI 回复
 * - 支持思考链（reasoning）内容的流式输出
 * - 支持模型选择和推理开关控制
 */
interface StreamingCompletionPort {
    /**
     * 流式文本补全，逐 chunk 回调，支持推理内容和取消检测。
     * @param model 模型名
     * @param messages 对话消息列表
     * @param onChunk 每块内容的回调
     * @param isCancelled 取消检测函数
     * @param thinkingEnabled 是否启用思考链
     * @param includeReasoning 是否暴露推理过程到回调
     * @return 流式调用的最终结果
     */
    fun streamText(
        model: String,
        messages: List<DeepSeekMessage>,
        onChunk: (DeepSeekStreamChunk) -> Unit,
        isCancelled: () -> Boolean,
        thinkingEnabled: Boolean,
        includeReasoning: Boolean,
    ): DeepSeekTokenStreamResult
}
