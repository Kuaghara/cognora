package com.eduapp.backen.domain.model

/** AI 拍照判题的结构化结果（级联各级统一产出该模型）。 */
data class PhotoJudgeResult(
    val isCorrect: Boolean,
    val score: Int,
    val errorType: String,
    val standardAnswer: String,
    val explanation: String,
    val knowledgeTags: List<String>,
    val confidence: Int
)

/** 助学团单个角色/工具的执行轨迹。 */
data class AgentExecutionTrace(
    val agent: String,
    val status: String,
    val model: String? = null,
    val durationMs: Long? = null,
    val message: String? = null
)
