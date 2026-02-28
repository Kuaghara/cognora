package com.eduapp.backen.service

import com.eduapp.backen.domain.model.RecommendationDraft
import com.eduapp.backen.dto.response.RecommendationResponse
import com.eduapp.backen.repository.RecommendationRepository
import com.eduapp.backen.repository.WrongBookRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.springframework.stereotype.Service

@Service
class RecommendationService(
    private val wrongBookRepository: WrongBookRepository,
    private val recommendationRepository: RecommendationRepository,
    private val recommendationEngine: RecommendationEngine,
    private val recommendationReasonEnhancer: RecommendationReasonEnhancer
) {
    fun refreshRecommendations(userId: Long): List<RecommendationDraft> {
        val wrongItems = wrongBookRepository.findByUser(userId)
        val tagCountIndex = wrongItems
            .groupBy { it.knowledgeTag }
            .mapValues { (_, rows) -> rows.maxOfOrNull { it.errorCount } ?: 0 }
        val drafts = recommendationEngine.build(userId, wrongItems).map { draft ->
            val enhancedReason = runCatching {
                recommendationReasonEnhancer.enhance(
                    baseReason = draft.reason,
                    knowledgeTag = draft.knowledgeTag,
                    errorCount = tagCountIndex[draft.knowledgeTag] ?: 0
                )
            }.getOrDefault(draft.reason)
            draft.copy(reason = enhancedReason)
        }
        recommendationRepository.replaceForUser(userId, drafts)
        return drafts
    }

    fun list(userId: Long): List<RecommendationResponse> {
        val existing = recommendationRepository.findByUser(userId)
        if (existing.isEmpty()) {
            refreshRecommendations(userId)
        }

        return recommendationRepository.findByUser(userId).map {
            RecommendationResponse(
                id = it.id,
                questionText = it.questionText,
                knowledgeTag = it.knowledgeTag,
                reason = it.reason,
                priority = it.priority,
                createdAt = UtcDateTimeFormatter.format(it.createdAt)
            )
        }
    }
}

