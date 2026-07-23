package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceWorkspaceConfigUpdateRequest
import com.eduapp.backen.dto.response.SpaceWorkspaceAssistantCardResponse
import com.eduapp.backen.dto.response.SpaceWorkspaceConfigResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.LearningSpaceRow
import com.eduapp.backen.repository.SpaceWorkspaceConfigRepository
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.RequestIdContext
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

/**
 * 空间工作区配置服务，管理主功能和副功能列表，按模板预设提供默认配置。
 */
@Service
class SpaceWorkspaceConfigService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val spaceAssistantPersonaService: SpaceAssistantPersonaService,
    private val spaceWorkspaceConfigRepository: SpaceWorkspaceConfigRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 获取空间工作区配置，包含主功能、副功能和助教卡片
    fun get(spaceId: Long, userId: Long): SpaceWorkspaceConfigResponse {
        userRepository.ensureUser(userId)
        val space = requireSpaceOwner(spaceId = spaceId, userId = userId)
        val preset = resolveSpacePreset(space)

        val saved = spaceWorkspaceConfigRepository.findByUserAndSpace(userId, spaceId)
        val secondaryFeatures = normalizeStoredSecondaryFeatures(
            codes = saved?.secondaryFeatures ?: defaultSecondaryFeaturesByPreset(preset),
            preset = preset
        )
        val persona = spaceAssistantPersonaService.get(spaceId = spaceId, userId = userId)
        return SpaceWorkspaceConfigResponse(
            spaceId = spaceId,
            primaryFeatures = primaryFeaturesByPreset(preset),
            secondaryFeatures = secondaryFeatures,
            assistantCard = SpaceWorkspaceAssistantCardResponse(
                title = "专属AI",
                assistantName = sanitizeAssistantName(persona.assistantName),
                personaDescription = persona.assistantBio,
                quickAskEnabled = true
            )
        )
    }

    // 更新空间工作区副功能配置
    fun update(spaceId: Long, request: SpaceWorkspaceConfigUpdateRequest): SpaceWorkspaceConfigResponse {
        userRepository.ensureUser(request.userId)
        val space = requireSpaceOwner(spaceId = spaceId, userId = request.userId)
        val preset = resolveSpacePreset(space)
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
            primaryFeatures = primaryFeaturesByPreset(preset),
            secondaryFeatures = normalizeStoredSecondaryFeatures(saved.secondaryFeatures, preset),
            assistantCard = SpaceWorkspaceAssistantCardResponse(
                title = "专属AI",
                assistantName = sanitizeAssistantName(persona.assistantName),
                personaDescription = persona.assistantBio,
                quickAskEnabled = true
            )
        )
    }

    private fun requireSpaceOwner(spaceId: Long, userId: Long): LearningSpaceRow {
        return learningSpaceRepository.findByIdAndUser(spaceId, userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")
    }

    private fun resolveSpacePreset(space: LearningSpaceRow): LearningSpacePreset {
        return LearningSpacePreset.fromCode(space.presetType) ?: detectSpacePreset(space.name)
    }

    private fun validateSecondaryFeatures(codes: List<String>): List<String> {
        if (codes.size > MAX_SECONDARY_FEATURES) {
            throw BadRequestException("辅助功能数量不能超过 $MAX_SECONDARY_FEATURES 个")
        }

        val normalized = codes.map { it.trim() }
        if (normalized.any { it.isBlank() }) {
            throw BadRequestException("辅助功能列表中不能包含空编码")
        }

        val mapped = normalized.map(::normalizeLegacySecondaryFeatureCode)
        if (mapped.any { !SECONDARY_FEATURE_WHITELIST.contains(it) }) {
            val invalidCodes = mapped.filterNot { SECONDARY_FEATURE_WHITELIST.contains(it) }
            throw BadRequestException("辅助功能列表包含不支持的编码：${invalidCodes.joinToString("、")}")
        }

        if (mapped.size != mapped.distinct().size) {
            throw BadRequestException("辅助功能列表中不能包含重复编码")
        }
        return mapped
    }

    private fun normalizeStoredSecondaryFeatures(codes: List<String>, preset: LearningSpacePreset): List<String> {
        val normalized = codes
            .map { it.trim() }
            .filter { it.isNotBlank() }
            .map(::normalizeLegacySecondaryFeatureCode)
            .filter { SECONDARY_FEATURE_WHITELIST.contains(it) }
            .distinct()
        return if (normalized.isEmpty()) {
            defaultSecondaryFeaturesByPreset(preset)
        } else {
            normalized
        }
    }

    private fun normalizeLegacySecondaryFeatureCode(code: String): String {
        return SECONDARY_FEATURE_ALIAS_MAP[code] ?: code
    }

    private fun sanitizeAssistantName(name: String): String {
        val normalized = name.trim()
        return normalized.ifBlank { "专属AI" }
    }

    private fun defaultSecondaryFeaturesByPreset(preset: LearningSpacePreset): List<String> {
        return when (preset) {
            LearningSpacePreset.Postgrad -> listOf(
                SecondaryFeaturePhotoSolve,
                SecondaryFeatureWrongbookQuick,
                SecondaryFeaturePostgradPastExamCheckin,
                SecondaryFeaturePostgradMajorProgress
            )

            LearningSpacePreset.Cet -> listOf(
                SecondaryFeatureCetVocabChallenge,
                SecondaryFeatureCetListeningTimer,
                SecondaryFeatureCetWritingTemplates,
                SecondaryFeatureCetReadingTimer
            )

            LearningSpacePreset.Custom -> listOf(
                SecondaryFeaturePhotoSolve,
                SecondaryFeatureReciteImageCheck,
                SecondaryFeatureWrongbookQuick,
                SecondaryFeatureCommonResourceList
            )
        }
    }

    private fun primaryFeaturesByPreset(preset: LearningSpacePreset): List<String> {
        return when (preset) {
            LearningSpacePreset.Postgrad,
            LearningSpacePreset.Cet -> listOf("plan", "wrongbook", "curated_library")

            LearningSpacePreset.Custom -> listOf("plan", "wrongbook")
        }
    }

    companion object {
        private const val MAX_SECONDARY_FEATURES = 24

        private const val SecondaryFeaturePhotoSolve = "photo_solve"
        private const val SecondaryFeatureReciteImageCheck = "recite_image_check"
        private const val SecondaryFeatureWrongbookQuick = "wrongbook_quick"

        private const val SecondaryFeaturePostgradPastExamCheckin = "postgrad_past_exam_checkin"
        private const val SecondaryFeaturePostgradMajorProgress = "postgrad_major_progress"
        private const val SecondaryFeaturePostgradSchoolCard = "postgrad_school_card"
        private const val SecondaryFeaturePostgradPoliticsChecklist = "postgrad_politics_checklist"

        private const val SecondaryFeatureCetVocabChallenge = "cet_vocab_challenge"
        private const val SecondaryFeatureCetListeningTimer = "cet_listening_timer"
        private const val SecondaryFeatureCetWritingTemplates = "cet_writing_templates"
        private const val SecondaryFeatureCetReadingTimer = "cet_reading_timer"

        private const val SecondaryFeatureCommonPomodoro = "common_pomodoro"
        private const val SecondaryFeatureCommonStudyCalendar = "common_study_calendar"
        private const val SecondaryFeatureCommonResourceList = "common_resource_list"

        private val SECONDARY_FEATURE_ALIAS_MAP = mapOf(
            "voice_recognition" to SecondaryFeatureWrongbookQuick,
            "more_placeholder" to SecondaryFeatureCommonResourceList
        )

        private val SECONDARY_FEATURE_WHITELIST = setOf(
            SecondaryFeaturePhotoSolve,
            SecondaryFeatureReciteImageCheck,
            SecondaryFeatureWrongbookQuick,
            SecondaryFeaturePostgradPastExamCheckin,
            SecondaryFeaturePostgradMajorProgress,
            SecondaryFeaturePostgradSchoolCard,
            SecondaryFeaturePostgradPoliticsChecklist,
            SecondaryFeatureCetVocabChallenge,
            SecondaryFeatureCetListeningTimer,
            SecondaryFeatureCetWritingTemplates,
            SecondaryFeatureCetReadingTimer,
            SecondaryFeatureCommonPomodoro,
            SecondaryFeatureCommonStudyCalendar,
            SecondaryFeatureCommonResourceList
        )
    }
}
