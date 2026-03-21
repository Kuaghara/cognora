package com.eduapp.backen.service

import com.eduapp.backen.dto.response.SpaceCuratedContentItemResponse
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.SpaceCuratedContentRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.springframework.stereotype.Service

@Service
class SpaceCuratedContentService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val spaceCuratedContentRepository: SpaceCuratedContentRepository
) {
    fun list(spaceId: Long, userId: Long): List<SpaceCuratedContentItemResponse> {
        userRepository.ensureUser(userId)
        ensureSpaceOwner(spaceId = spaceId, userId = userId)
        return spaceCuratedContentRepository.findEnabledBySpace(spaceId).map { row ->
            SpaceCuratedContentItemResponse(
                id = row.id,
                spaceId = row.spaceId,
                category = row.category,
                title = row.title,
                summary = row.summary,
                content = row.content,
                tags = row.tags,
                sortOrder = row.sortOrder,
                updatedAt = UtcDateTimeFormatter.format(row.updatedAt)
            )
        }
    }

    private fun ensureSpaceOwner(spaceId: Long, userId: Long) {
        val exists = learningSpaceRepository.findByIdAndUser(spaceId, userId)
        if (exists == null) {
            throw ResourceNotFoundException("学习空间不存在或无权访问")
        }
    }
}

