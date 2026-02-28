package org.example

import ai.koog.agents.core.agent.AIAgent
import ai.koog.prompt.executor.clients.deepseek.DeepSeekLLMClient
import ai.koog.prompt.executor.clients.deepseek.DeepSeekModels
import ai.koog.prompt.executor.llms.SingleLLMPromptExecutor

suspend fun main() {
    val apiKey = System.getenv("DEEPSEEK_API_KEY")
        ?: error("未设置 DEEPSEEK_API_KEY 环境变量")

    val deepSeekClient = DeepSeekLLMClient(apiKey)
    val agent = AIAgent(
        promptExecutor = SingleLLMPromptExecutor(deepSeekClient),
        llmModel = DeepSeekModels.DeepSeekChat
    )

    val result = agent.run("用一句话说明。请用中文分三点解释协程，每点先写小标题再")
    println("===== AI 回复开始 =====")
    println(result)
    println("===== AI 回复结束 =====")
}
