package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceFeatureDataUpsertRequest
import com.eduapp.backen.dto.response.SpaceFeatureDataResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.SpaceFeatureDataRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import com.fasterxml.jackson.databind.node.NullNode
import org.springframework.stereotype.Service

@Service
class SpaceFeatureDataService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val spaceFeatureDataRepository: SpaceFeatureDataRepository,
    private val objectMapper: ObjectMapper
) {
    fun get(spaceId: Long, userId: Long, featureCode: String): SpaceFeatureDataResponse {
        userRepository.ensureUser(userId)
        requireSpaceOwner(spaceId = spaceId, userId = userId)
        val normalizedFeatureCode = normalizeFeatureCode(featureCode)

        val row = spaceFeatureDataRepository.findByUserSpaceAndCode(
            userId = userId,
            spaceId = spaceId,
            featureCode = normalizedFeatureCode
        )

        return SpaceFeatureDataResponse(
            spaceId = spaceId,
            featureCode = normalizedFeatureCode,
            payload = row?.payloadJson?.let(::decodePayload),
            updatedAt = row?.updatedAt?.let(UtcDateTimeFormatter::format)
        )
    }

    fun upsert(
        spaceId: Long,
        featureCode: String,
        request: SpaceFeatureDataUpsertRequest
    ): SpaceFeatureDataResponse {
        userRepository.ensureUser(request.userId)
        requireSpaceOwner(spaceId = spaceId, userId = request.userId)
        val normalizedFeatureCode = normalizeFeatureCode(featureCode)

        val saved = spaceFeatureDataRepository.upsert(
            userId = request.userId,
            spaceId = spaceId,
            featureCode = normalizedFeatureCode,
            payloadJson = encodePayload(request.payload)
        )

        return SpaceFeatureDataResponse(
            spaceId = saved.spaceId,
            featureCode = saved.featureCode,
            payload = decodePayload(saved.payloadJson),
            updatedAt = UtcDateTimeFormatter.format(saved.updatedAt)
        )
    }

    private fun requireSpaceOwner(spaceId: Long, userId: Long) {
        learningSpaceRepository.findByIdAndUser(spaceId, userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")
    }

    private fun normalizeFeatureCode(rawCode: String): String {
        val normalized = rawCode.trim().lowercase()
        if (normalized.isBlank()) {
            throw BadRequestException("featureCode 不能为空")
        }
        if (!SUPPORTED_FEATURE_CODES.contains(normalized)) {
            throw BadRequestException("featureCode 不支持：$normalized")
        }
        return normalized
    }

    private fun encodePayload(payload: JsonNode?): String {
        return objectMapper.writeValueAsString(payload ?: NullNode.instance)
    }

    private fun decodePayload(payloadJson: String): JsonNode? {
        return runCatching { objectMapper.readTree(payloadJson) }
            .getOrNull()
            ?.takeUnless { it.isNull }
    }

    companion object {
        private val SUPPORTED_FEATURE_CODES = setOf(
            "common_resource_list",
            "cet_writing_templates",
            "postgrad_school_card",
            "postgrad_past_exam_checkin",
            "postgrad_politics_checklist"
        )
    }
}
