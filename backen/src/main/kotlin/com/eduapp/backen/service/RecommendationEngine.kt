package com.eduapp.backen.service

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.repository.WrongBookRow
import org.springframework.stereotype.Component

@Component
class RecommendationEngine {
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
