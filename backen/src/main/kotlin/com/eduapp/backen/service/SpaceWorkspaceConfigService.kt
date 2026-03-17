package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceWorkspaceConfigUpdateRequest
import com.eduapp.backen.dto.response.SpaceWorkspaceAssistantCardResponse
import com.eduapp.backen.dto.response.SpaceWorkspaceConfigResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.SpaceWorkspaceConfigRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service
class SpaceWorkspaceConfigService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val spaceAssistantPersonaService: SpaceAssistantPersonaService,
    private val spaceWorkspaceConfigRepository: SpaceWorkspaceConfigRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun get(spaceId: Long, userId: Long): SpaceWorkspaceConfigResponse {
        userRepository.ensureUser(userId)
        ensureSpaceOwner(spaceId, userId)

        val saved = spaceWorkspaceConfigRepository.findByUserAndSpace(userId, spaceId)
        val secondaryFeatures = normalizeStoredSecondaryFeatures(
            saved?.secondaryFeatures ?: DEFAULT_SECONDARY_FEATURES
        )
        val persona = spaceAssistantPersonaService.get(spaceId = spaceId, userId = userId)
        return SpaceWorkspaceConfigResponse(
            spaceId = spaceId,
            primaryFeatures = PRIMARY_FEATURES,
            secondaryFeatures = secondaryFeatures,
            assistantCard = SpaceWorkspaceAssistantCardResponse(
                title = ASSISTANT_CARD_TITLE,
                assistantName = sanitizeAssistantName(persona.assistantName),
                personaDescription = "语气：${persona.tone}；风格：${persona.responseStyle}",
                quickAskEnabled = persona.proactivePlan
            )
        )
    }

    fun update(spaceId: Long, request: SpaceWorkspaceConfigUpdateRequest): SpaceWorkspaceConfigResponse {
        userRepository.ensureUser(request.userId)
        ensureSpaceOwner(spaceId, request.userId)
        val normalizedSecondaryFeatures = validateSecondaryFeatures(request.secondaryFeatures)

        val saved = spaceWorkspaceConfigRepository.upsert(
            userId = request.userId,
            spaceId = spaceId,
            secondaryFeatures = normalizedSecondaryFeatures
        )
        val persona = spaceAssistantPersonaService.get(spaceId = spaceId, userId = request.userId)
        log.info(
            "workspace_config_update requestId={} userId={} spaceId={} secondaryCount={}",
            RequestIdContext.get(),
            request.userId,
            spaceId,
            normalizedSecondaryFeatures.size
        )
        return SpaceWorkspaceConfigResponse(
            spaceId = spaceId,
            primaryFeatures = PRIMARY_FEATURES,
            secondaryFeatures = normalizeStoredSecondaryFeatures(saved.secondaryFeatures),
            assistantCard = SpaceWorkspaceAssistantCardResponse(
                title = ASSISTANT_CARD_TITLE,
                assistantName = sanitizeAssistantName(persona.assistantName),
                personaDescription = "语气：${persona.tone}；风格：${persona.responseStyle}",
                quickAskEnabled = persona.proactivePlan
            )
        )
    }

    private fun ensureSpaceOwner(spaceId: Long, userId: Long) {
        val exists = learningSpaceRepository.findByIdAndUser(spaceId, userId)
        if (exists == null) {
            throw ResourceNotFoundException("学习空间不存在或无权访问")
        }
    }

    private fun validateSecondaryFeatures(codes: List<String>): List<String> {
        if (codes.size > MAX_SECONDARY_FEATURES) {
            throw BadRequestException("secondaryFeatures 数量不能超过 $MAX_SECONDARY_FEATURES")
        }

        val normalized = codes.map { it.trim() }
        if (normalized.any { it.isBlank() }) {
            throw BadRequestException("secondaryFeatures 不能包含空 code")
        }

        val mapped = normalized.map(::normalizeLegacySecondaryFeatureCode)
        if (mapped.any { !SECONDARY_FEATURE_WHITELIST.contains(it) }) {
            val invalidCodes = mapped.filterNot { SECONDARY_FEATURE_WHITELIST.contains(it) }
            throw BadRequestException("secondaryFeatures 包含不支持的 code: ${invalidCodes.joinToString(",")}")
        }

        if (mapped.size != mapped.distinct().size) {
            throw BadRequestException("secondaryFeatures 不能包含重复 code")
        }
        return mapped
    }

    private fun normalizeStoredSecondaryFeatures(codes: List<String>): List<String> {
        val normalized = codes
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map(::normalizeLegacySecondaryFeatureCode)
            .filter { SECONDARY_FEATURE_WHITELIST.contains(it) }
            .distinct()
        return if (normalized.isEmpty()) {
            DEFAULT_SECONDARY_FEATURES
        } else {
            normalized
        }
    }

    private fun normalizeLegacySecondaryFeatureCode(code: String): String {
        return SECONDARY_FEATURE_ALIAS_MAP[code] ?: code
    }

    private fun sanitizeAssistantName(name: String): String {
        val normalized = name.replace("AI助理", "学习教练").trim()
        return normalized.ifBlank { ASSISTANT_CARD_TITLE }
    }

    companion object {
        private const val ASSISTANT_CARD_TITLE = "学习教练"
        private const val MAX_SECONDARY_FEATURES = 8
        private val PRIMARY_FEATURES = listOf("plan", "wrongbook")
        private val DEFAULT_SECONDARY_FEATURES = listOf(
            "photo_solve",
            "recite_image_check",
            "wrongbook_quick",
            "reserved_slot"
        )
        private val SECONDARY_FEATURE_ALIAS_MAP = mapOf(
            "voice_recognition" to "wrongbook_quick",
            "more_placeholder" to "reserved_slot"
        )
        private val SECONDARY_FEATURE_WHITELIST = DEFAULT_SECONDARY_FEATURES.toSet()
    }
}
