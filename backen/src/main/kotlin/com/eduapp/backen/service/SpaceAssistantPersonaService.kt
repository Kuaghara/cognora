package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceAssistantPersonaUpdateRequest
import com.eduapp.backen.dto.response.SpaceAssistantPersonaResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.AssistantPersonaRepository
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.springframework.stereotype.Service
import java.time.LocalDateTime

private const val LEGACY_ASSISTANT_TONE = "鼓励型"
private const val LEGACY_ASSISTANT_RESPONSE_STYLE = "步骤清晰"

data class AssistantPersonaProfile(
    val assistantName: String,
    val assistantAvatarKey: String,
    val assistantBio: String,
    val tone: String = LEGACY_ASSISTANT_TONE,
    val responseStyle: String = LEGACY_ASSISTANT_RESPONSE_STYLE,
    val proactivePlan: Boolean = true
)

/**
 * 空间AI助教人设服务，管理每个空间的助教人设（名称/头像/简介/语调/回应风格），缺失时自动创建默认人设。
 */
@Service
class SpaceAssistantPersonaService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val assistantPersonaRepository: AssistantPersonaRepository
) {
    // 获取空间助教人设，若不存在则自动创建默认人设
    fun get(spaceId: Long, userId: Long): SpaceAssistantPersonaResponse {
        userRepository.ensureUser(userId)
        ensureSpaceOwner(spaceId, userId)

        val existing = assistantPersonaRepository.findByUserAndSpace(userId, spaceId)
        val row = existing ?: assistantPersonaRepository.upsert(
            userId = userId,
            spaceId = spaceId,
            assistantName = DEFAULT_NAME,
            assistantAvatarKey = DEFAULT_AVATAR_KEY,
            assistantBio = DEFAULT_BIO
        )
        return toResponse(
            id = row.id,
            userId = row.userId,
            spaceId = row.spaceId,
            assistantName = row.assistantName,
            assistantAvatarKey = row.assistantAvatarKey,
            assistantBio = row.assistantBio,
            createdAt = row.createdAt,
            updatedAt = row.updatedAt
        )
    }

    // 更新空间助教人设的名称、头像或简介
    fun update(spaceId: Long, request: SpaceAssistantPersonaUpdateRequest): SpaceAssistantPersonaResponse {
        userRepository.ensureUser(request.userId)
        ensureSpaceOwner(spaceId, request.userId)

        val saved = assistantPersonaRepository.upsert(
            userId = request.userId,
            spaceId = spaceId,
            assistantName = normalizeName(request.assistantName),
            assistantAvatarKey = normalizeAvatarKey(request.assistantAvatarKey),
            assistantBio = normalizeBio(request.assistantBio)
        )
        return toResponse(
            id = saved.id,
            userId = saved.userId,
            spaceId = saved.spaceId,
            assistantName = saved.assistantName,
            assistantAvatarKey = saved.assistantAvatarKey,
            assistantBio = saved.assistantBio,
            createdAt = saved.createdAt,
            updatedAt = saved.updatedAt
        )
    }

    // 获取指定空间的有效助教人设信息，无空间时返回默认人设
    fun getEffectiveForSpace(userId: Long, spaceId: Long?): AssistantPersonaProfile {
        if (spaceId == null) {
            return AssistantPersonaProfile(
                assistantName = DEFAULT_NAME,
                assistantAvatarKey = DEFAULT_AVATAR_KEY,
                assistantBio = DEFAULT_BIO
            )
        }
        val row = assistantPersonaRepository.findByUserAndSpace(userId, spaceId)
        return if (row == null) {
            AssistantPersonaProfile(
                assistantName = DEFAULT_NAME,
                assistantAvatarKey = DEFAULT_AVATAR_KEY,
                assistantBio = DEFAULT_BIO
            )
        } else {
            AssistantPersonaProfile(
                assistantName = row.assistantName,
                assistantAvatarKey = row.assistantAvatarKey,
                assistantBio = row.assistantBio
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
        if (value.isBlank()) return DEFAULT_NAME
        if (!NAME_PATTERN.matches(value)) {
            throw BadRequestException("助教名称仅支持 2 到 16 位中文、英文字母或数字")
        }
        return value
    }

    private fun normalizeAvatarKey(raw: String): String {
        val value = raw.trim()
        return if (value.isBlank()) DEFAULT_AVATAR_KEY else value.take(64)
    }

    private fun normalizeBio(raw: String): String {
        val normalized = raw
            .replace("\r\n", "\n")
            .trim()
        if (normalized.length !in 20..100) {
            throw BadRequestException("助教人设简介长度必须在 20 到 100 个字符之间")
        }
        if (!BIO_TEXT_PATTERN.matches(normalized)) {
            throw BadRequestException("助教人设简介仅支持纯文字内容，不支持 Markdown、HTML 或链接")
        }
        return normalized
    }

    private fun toResponse(
        id: Long,
        userId: Long,
        spaceId: Long,
        assistantName: String,
        assistantAvatarKey: String,
        assistantBio: String,
        createdAt: LocalDateTime,
        updatedAt: LocalDateTime
    ): SpaceAssistantPersonaResponse {
        return SpaceAssistantPersonaResponse(
            id = id,
            userId = userId,
            spaceId = spaceId,
            assistantName = assistantName,
            assistantAvatarKey = assistantAvatarKey,
            assistantBio = assistantBio,
            createdAt = UtcDateTimeFormatter.format(createdAt),
            updatedAt = UtcDateTimeFormatter.format(updatedAt)
        )
    }

    companion object {
        private const val DEFAULT_NAME = "学习教练"
        private const val DEFAULT_AVATAR_KEY = "coach"
        private const val DEFAULT_BIO = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。"
        private val NAME_PATTERN = Regex("^[\\u4e00-\\u9fa5A-Za-z0-9]{2,16}$")
        private val BIO_TEXT_PATTERN =
            Regex("^[\\u4e00-\\u9fa5A-Za-z0-9，。！？；：、“”‘’（）()《》【】—…,.!?:;\\-\\s]+$")
    }
}

