package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceCreateRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.dto.response.LearningSpaceResponse
import com.eduapp.backen.dto.response.SpaceDeleteResponse
import com.eduapp.backen.dto.response.SpaceTemplateOptionResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.NoActiveSpaceException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.LearningSpaceRow
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.RequestIdContext
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate

/**
 * 学习空间核心服务，管理空间的创建、激活、更新、软删除，支持模板自动检测和唯一空间名校验。
 */
@Service
class LearningSpaceService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val clock: Clock
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 列出用户的所有学习空间
    fun list(userId: Long): List<LearningSpaceResponse> {
        userRepository.ensureUser(userId)
        return learningSpaceRepository.listByUser(userId).map(::toResponse)
    }

    // 列出可用的空间模板选项
    fun listTemplates(userId: Long): List<SpaceTemplateOptionResponse> {
        userRepository.ensureUser(userId)
        return learningSpaceTemplateOptions().map { option ->
            SpaceTemplateOptionResponse(
                code = option.code,
                label = option.label,
                defaultSpaceName = option.defaultSpaceName,
                description = option.description,
                isPreset = option.preset != LearningSpacePreset.Custom
            )
        }
    }

    // 获取用户当前激活的学习空间
    fun current(userId: Long): LearningSpaceResponse {
        userRepository.ensureUser(userId)
        val active = learningSpaceRepository.findActiveByUser(userId)
            ?: throw NoActiveSpaceException("当前用户没有激活的学习空间，请先选择或创建空间")
        return toResponse(active)
    }

    // 获取用户当前激活的空间ID，无激活空间时抛出异常
    fun requireActiveSpaceId(userId: Long): Long {
        userRepository.ensureUser(userId)
        return learningSpaceRepository.findActiveByUser(userId)?.id
            ?: throw NoActiveSpaceException("当前用户没有激活的学习空间，请先选择或创建空间")
    }

    // 创建新的学习空间，首空间自动激活
    fun create(request: SpaceCreateRequest): LearningSpaceResponse {
        userRepository.ensureUser(request.userId)
        val preset = resolveCreatePreset(request.templateType, request.name)
        val name = resolveCreateName(
            userId = request.userId,
            rawName = request.name,
            preset = preset
        )
        val goal = normalizeGoal(request.goal)
        validateGoalWithExamDate(goal = goal, examDate = request.examDate)
        validateUniqueName(userId = request.userId, name = name, excludeId = null)

        val hasActive = learningSpaceRepository.findActiveByUser(request.userId) != null
        val row = learningSpaceRepository.create(
            userId = request.userId,
            name = name,
            presetType = preset.code,
            goal = goal,
            examDate = request.examDate,
            activate = !hasActive
        )
        log.info(
            "space_create requestId={} userId={} spaceId={} templateType={} autoActivated={}",
            RequestIdContext.get(),
            request.userId,
            row.id,
            preset.code,
            !hasActive
        )
        return toResponse(row)
    }

    // 更新学习空间的名称、目标或考试日期
    fun update(spaceId: Long, request: SpaceUpdateRequest): LearningSpaceResponse {
        userRepository.ensureUser(request.userId)
        val existing = learningSpaceRepository.findByIdAndUser(spaceId, request.userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")

        val mergedName = request.name?.let(::normalizeName) ?: existing.name
        val mergedGoal = if (request.goal != null) normalizeGoal(request.goal) else existing.goal
        val mergedExamDate = request.examDate ?: existing.examDate
        validateGoalWithExamDate(goal = mergedGoal, examDate = mergedExamDate)
        validateUniqueName(userId = request.userId, name = mergedName, excludeId = spaceId)

        val saved = learningSpaceRepository.update(
            id = spaceId,
            userId = request.userId,
            name = mergedName,
            goal = mergedGoal,
            examDate = mergedExamDate
        ) ?: throw ResourceNotFoundException("学习空间不存在或无权访问")
        return toResponse(saved)
    }

    // 清除空间的目标和考试倒计时
    fun clearCountdown(spaceId: Long, userId: Long): LearningSpaceResponse {
        userRepository.ensureUser(userId)
        val existing = learningSpaceRepository.findByIdAndUser(spaceId, userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")

        val saved = learningSpaceRepository.update(
            id = spaceId,
            userId = userId,
            name = existing.name,
            goal = null,
            examDate = null
        ) ?: throw ResourceNotFoundException("学习空间不存在或无权访问")
        return toResponse(saved)
    }

    // 激活指定的学习空间
    fun activate(spaceId: Long, userId: Long): LearningSpaceResponse {
        userRepository.ensureUser(userId)
        val activated = learningSpaceRepository.activate(spaceId, userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")
        log.info(
            "space_activate requestId={} userId={} spaceId={}",
            RequestIdContext.get(),
            userId,
            spaceId
        )
        return toResponse(activated)
    }

    // 软删除学习空间，若删除的是激活空间则自动切换激活
    fun delete(spaceId: Long, userId: Long): SpaceDeleteResponse {
        userRepository.ensureUser(userId)
        val deleted = learningSpaceRepository.softDelete(spaceId, userId)
            ?: throw ResourceNotFoundException("学习空间不存在或无权访问")

        if (deleted.isActive) {
            learningSpaceRepository.activateMostRecentlyUpdated(userId)
        }

        log.info(
            "space_delete requestId={} userId={} spaceId={} wasActive={}",
            RequestIdContext.get(),
            userId,
            spaceId,
            deleted.isActive
        )
        return SpaceDeleteResponse(deleted = true, id = spaceId)
    }

    // 确保用户有激活的空间，兜底激活最近更新的空间
    // 只负责兜底激活已有空间，不再自动创建预设空间。
    fun ensureDefaultSpace(userId: Long): LearningSpaceResponse {
        userRepository.ensureUser(userId)
        val active = learningSpaceRepository.findActiveByUser(userId)
            ?: learningSpaceRepository.activateMostRecentlyUpdated(userId)
            ?: throw NoActiveSpaceException("当前用户没有激活的学习空间，请先选择或创建空间")
        return toResponse(active)
    }

    private fun resolveCreatePreset(templateType: String?, rawName: String?): LearningSpacePreset {
        LearningSpacePreset.fromCode(templateType)?.let { return it }
        val safeName = rawName?.trim().orEmpty()
        return if (safeName.isBlank()) {
            LearningSpacePreset.Custom
        } else {
            detectSpacePreset(safeName)
        }
    }

    private fun resolveCreateName(userId: Long, rawName: String?, preset: LearningSpacePreset): String {
        val candidate = rawName?.trim().orEmpty()
        if (candidate.isNotBlank()) return normalizeName(candidate)
        if (preset == LearningSpacePreset.Custom) {
            throw BadRequestException("自定义空间必须填写名称")
        }
        val baseName = defaultSpaceNameByPreset(preset)
        return nextAvailableTemplateName(userId = userId, baseName = baseName)
    }

    private fun nextAvailableTemplateName(userId: Long, baseName: String): String {
        if (!learningSpaceRepository.existsByName(userId = userId, name = baseName)) {
            return baseName
        }
        var suffix = 2
        while (suffix <= MAX_TEMPLATE_NAME_SUFFIX) {
            val candidate = "$baseName $suffix"
            if (!learningSpaceRepository.existsByName(userId = userId, name = candidate)) {
                return candidate
            }
            suffix += 1
        }
        throw BadRequestException("同名模板空间过多，请手动输入空间名称")
    }

    private fun validateUniqueName(userId: Long, name: String, excludeId: Long?) {
        if (learningSpaceRepository.existsByName(userId = userId, name = name, excludeId = excludeId)) {
            throw BadRequestException("同一用户下学习空间名称不能重复")
        }
    }

    private fun normalizeName(raw: String): String {
        val value = raw.trim()
        if (value.isBlank()) throw BadRequestException("学习空间名称不能为空")
        if (value.length > 128) throw BadRequestException("学习空间名称长度不能超过 128")
        return value
    }

    private fun normalizeGoal(raw: String?): String? {
        if (raw == null) return null
        val value = raw.trim()
        if (value.isBlank()) return null
        if (value.length > 255) throw BadRequestException("学习目标长度不能超过 255")
        return value
    }

    private fun validateGoalWithExamDate(goal: String?, examDate: LocalDate?) {
        if (examDate != null && goal.isNullOrBlank()) {
            throw BadRequestException("设置目标日时必须填写目标")
        }
    }

    private fun toResponse(row: LearningSpaceRow): LearningSpaceResponse {
        val today = LocalDate.now(clock)
        val daysToExam = row.examDate?.toEpochDay()?.minus(today.toEpochDay())
        val preset = LearningSpacePreset.fromCode(row.presetType) ?: detectSpacePreset(row.name)
        return LearningSpaceResponse(
            id = row.id,
            userId = row.userId,
            name = row.name,
            templateType = preset.code,
            goal = row.goal,
            examDate = row.examDate?.toString(),
            daysToExam = daysToExam,
            isActive = row.isActive,
            createdAt = UtcDateTimeFormatter.format(row.createdAt),
            updatedAt = UtcDateTimeFormatter.format(row.updatedAt)
        )
    }

    companion object {
        private const val MAX_TEMPLATE_NAME_SUFFIX = 99
    }
}
