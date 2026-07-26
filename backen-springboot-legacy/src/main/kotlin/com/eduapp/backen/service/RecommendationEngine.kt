package com.eduapp.backen.service

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.repository.WrongBookRow
import org.springframework.stereotype.Component

/**
 * 推荐引擎，基于错题错误次数和薄弱知识标签构建规则推荐草稿，作为AI推荐的兜底方案。
 */
@Component
class RecommendationEngine {
    // 根据错题错误次数和更新时间构建规则推荐草稿
    fun build(userId: Long, wrongItems: List<WrongBookRow>): List<RecommendationDraft> {
        return wrongItems
            .sortedWith(compareByDescending<WrongBookRow> { it.errorCount }.thenByDescending { it.updatedAt })
            .take(10)
            .mapIndexed { index, row ->
                RecommendationDraft(
                    userId = userId,
                    questionText = "针对【${row.knowledgeTag}】设计1道巩固题：${row.questionText.take(40)}",
                    knowledgeTag = row.knowledgeTag,
                    reason = "该知识点近期错题较多，建议优先复习。",
                    answerText = row.correctAnswer.ifBlank { "参考答案：先梳理题意，再分步求解并写出结论。" },
                    priority = 100 - index
                )
            }
    }
}
