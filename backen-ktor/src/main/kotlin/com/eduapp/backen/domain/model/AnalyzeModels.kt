package com.eduapp.backen.domain.model

/**
 * 推荐题目草稿，用于批量生成推荐时暂存数据。
 *
 * ## 职责
 * - 承载 AI 生成的推荐题目数据（题目、知识点、理由、答案、优先级）
 * - 作为仓储批量写入的输入模型
 */
data class RecommendationDraft(
    val userId: Long,
    val questionText: String,
    val knowledgeTag: String,
    val reason: String,
    val answerText: String,
    val priority: Int
)
