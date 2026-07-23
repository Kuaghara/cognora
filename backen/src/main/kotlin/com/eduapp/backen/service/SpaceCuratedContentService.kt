package com.eduapp.backen.service

import com.eduapp.backen.dto.response.SpaceCuratedContentItemResponse
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.LearningSpaceRow
import com.eduapp.backen.repository.SpaceCuratedContentRepository
import com.eduapp.backen.repository.SpaceCuratedContentRow
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 空间精选内容服务，管理每个空间绑定的官方公告、资料链接等精选内容，支持同预设空间内容共享。
 */
@Service
class SpaceCuratedContentService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val spaceCuratedContentRepository: SpaceCuratedContentRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 获取空间的精选内容列表，无直接内容时回退到同预设空间的内容共享
    fun list(spaceId: Long, userId: Long): List<SpaceCuratedContentItemResponse> {
        userRepository.ensureUser(userId)
        val currentSpace = ensureSpaceOwner(spaceId = spaceId, userId = userId)

        val directRows = spaceCuratedContentRepository.findEnabledBySpace(spaceId)
        if (directRows.isNotEmpty()) {
            return toResponse(directRows)
        }

        val preset = resolvePresetForCurated(currentSpace)
        if (preset == LearningSpacePreset.Custom) {
            return emptyList()
        }

        val fallbackRows = findFallbackRowsByPreset(
            userId = userId,
            currentSpaceId = spaceId,
            preset = preset
        )
        if (fallbackRows.isNotEmpty()) {
            log.info(
                "curated_content_fallback userId={} spaceId={} preset={} fallbackCount={}",
                userId,
                spaceId,
                preset.code,
                fallbackRows.size
            )
        }
        return toResponse(fallbackRows)
    }

    private fun findFallbackRowsByPreset(
        userId: Long,
        currentSpaceId: Long,
        preset: LearningSpacePreset
    ): List<SpaceCuratedContentRow> {
        val candidates = learningSpaceRepository.listByUser(userId).filter { row ->
            row.id != currentSpaceId && resolvePresetForCurated(row) == preset
        }
        candidates.forEach { candidate ->
            val rows = spaceCuratedContentRepository.findEnabledBySpace(candidate.id)
            if (rows.isNotEmpty()) {
                return rows
            }
        }
        return emptyList()
    }

    private fun ensureSpaceOwner(spaceId: Long, userId: Long): LearningSpaceRow {
        return learningSpaceRepository.findByIdAndUser(spaceId, userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")
    }

    private fun resolvePresetForCurated(space: LearningSpaceRow): LearningSpacePreset {
        val presetByCode = LearningSpacePreset.fromCode(space.presetType) ?: LearningSpacePreset.Custom
        if (presetByCode != LearningSpacePreset.Custom) {
            return presetByCode
        }
        val inferred = detectSpacePreset(space.name)
        return if (inferred == LearningSpacePreset.Custom) {
            LearningSpacePreset.Custom
        } else {
            inferred
        }
    }

    private fun toResponse(rows: List<SpaceCuratedContentRow>): List<SpaceCuratedContentItemResponse> {
        return rows.map { row ->
            SpaceCuratedContentItemResponse(
                id = row.id,
                spaceId = row.spaceId,
                category = row.category,
                title = row.title,
                summary = row.summary?.let(::normalizeCuratedText),
                content = normalizeCuratedText(row.content),
                tags = row.tags,
                sortOrder = row.sortOrder,
                updatedAt = UtcDateTimeFormatter.format(row.updatedAt)
            )
        }
    }

    private fun normalizeCuratedText(raw: String): String {
        return raw
            .replace("\\r\\n", "\n")
            .replace("\\n", "\n")
            .replace("/n", "\n")
            .replace("\r\n", "\n")
            .trim()
    }

}
