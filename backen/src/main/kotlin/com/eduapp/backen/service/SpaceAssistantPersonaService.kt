package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceAssistantPersonaUpdateRequest
import com.eduapp.backen.dto.response.SpaceAssistantPersonaResponse
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.AssistantPersonaRepository
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.springframework.stereotype.Service
import java.time.LocalDateTime

data class AssistantPersonaProfile(
    val assistantName: String,
    val assistantAvatarKey: String,
    val tone: String,
    val responseStyle: String,
    val proactivePlan: Boolean
)

@Service
class SpaceAssistantPersonaService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val assistantPersonaRepository: AssistantPersonaRepository
) {
    fun get(spaceId: Long, userId: Long): SpaceAssistantPersonaResponse {
        userRepository.ensureUser(userId)
        ensureSpaceOwner(spaceId, userId)

        val existing = assistantPersonaRepository.findByUserAndSpace(userId, spaceId)
        val row = existing ?: assistantPersonaRepository.upsert(
            userId = userId,
            spaceId = spaceId,
            assistantName = DEFAULT_NAME,
            assistantAvatarKey = DEFAULT_AVATAR_KEY,
            tone = DEFAULT_TONE,
            responseStyle = DEFAULT_RESPONSE_STYLE,
            proactivePlan = true
        )
        return toResponse(
            id = row.id,
            userId = row.userId,
            spaceId = row.spaceId,
            assistantName = row.assistantName,
            assistantAvatarKey = row.assistantAvatarKey,
            tone = row.tone,
            responseStyle = row.responseStyle,
            proactivePlan = row.proactivePlan,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt
        )
    }

    fun update(spaceId: Long, request: SpaceAssistantPersonaUpdateRequest): SpaceAssistantPersonaResponse {
        userRepository.ensureUser(request.userId)
        ensureSpaceOwner(spaceId, request.userId)

        val saved = assistantPersonaRepository.upsert(
            userId = request.userId,
            spaceId = spaceId,
            assistantName = normalizeName(request.assistantName),
            assistantAvatarKey = normalizeAvatarKey(request.assistantAvatarKey),
            tone = normalizeTone(request.tone),
            responseStyle = normalizeResponseStyle(request.responseStyle),
            proactivePlan = request.proactivePlan
        )
        return toResponse(
            id = saved.id,
            userId = saved.userId,
            spaceId = saved.spaceId,
            assistantName = saved.assistantName,
            assistantAvatarKey = saved.assistantAvatarKey,
            tone = saved.tone,
            responseStyle = saved.responseStyle,
            proactivePlan = saved.proactivePlan,
            createdAt = saved.createdAt,
            updatedAt = saved.updatedAt
        )
    }

    fun getEffectiveForSpace(userId: Long, spaceId: Long?): AssistantPersonaProfile {
        if (spaceId == null) {
            return AssistantPersonaProfile(
                assistantName = DEFAULT_NAME,
                assistantAvatarKey = DEFAULT_AVATAR_KEY,
                tone = DEFAULT_TONE,
                responseStyle = DEFAULT_RESPONSE_STYLE,
                proactivePlan = true
            )
        }
        val row = assistantPersonaRepository.findByUserAndSpace(userId, spaceId)
        return if (row == null) {
            AssistantPersonaProfile(
                assistantName = DEFAULT_NAME,
                assistantAvatarKey = DEFAULT_AVATAR_KEY,
                tone = DEFAULT_TONE,
                responseStyle = DEFAULT_RESPONSE_STYLE,
                proactivePlan = true
            )
        } else {
            AssistantPersonaProfile(
                assistantName = row.assistantName,
                assistantAvatarKey = row.assistantAvatarKey,
                tone = row.tone,
                responseStyle = row.responseStyle,
                proactivePlan = row.proactivePlan
            )
        }
    }

    private fun ensureSpaceOwner(spaceId: Long, userId: Long) {
        val exists = learningSpaceRepository.findByIdAndUser(spaceId, userId)
        if (exists == null) {
            throw ResourceNotFoundException("学习空间不存在或无权访问")
        }
    }

    private fun normalizeName(raw: String): String {
        val value = raw.trim()
        return if (value.isBlank()) DEFAULT_NAME else value.take(64)
    }

    private fun normalizeAvatarKey(raw: String): String {
        val value = raw.trim()
        return if (value.isBlank()) DEFAULT_AVATAR_KEY else value.take(64)
    }

    private fun normalizeTone(raw: String): String {
        val value = raw.trim()
        return when {
            value.isBlank() -> DEFAULT_TONE
            value.length > 32 -> value.take(32)
            else -> value
        }
    }

    private fun normalizeResponseStyle(raw: String): String {
        val value = raw.trim()
        return when {
            value.isBlank() -> DEFAULT_RESPONSE_STYLE
            value.length > 32 -> value.take(32)
            else -> value
        }
    }

    private fun toResponse(
        id: Long,
        userId: Long,
        spaceId: Long,
        assistantName: String,
        assistantAvatarKey: String,
        tone: String,
        responseStyle: String,
        proactivePlan: Boolean,
        createdAt: LocalDateTime,
        updatedAt: LocalDateTime
    ): SpaceAssistantPersonaResponse {
        return SpaceAssistantPersonaResponse(
            id = id,
            userId = userId,
            spaceId = spaceId,
            assistantName = assistantName,
            assistantAvatarKey = assistantAvatarKey,
            tone = tone,
            responseStyle = responseStyle,
            proactivePlan = proactivePlan,
            createdAt = UtcDateTimeFormatter.format(createdAt),
            updatedAt = UtcDateTimeFormatter.format(updatedAt)
        )
    }

    companion object {
        private const val DEFAULT_NAME = "学习教练"
        private const val DEFAULT_AVATAR_KEY = "coach"
        private const val DEFAULT_TONE = "鼓励型"
        private const val DEFAULT_RESPONSE_STYLE = "步骤清晰"
    }
}
