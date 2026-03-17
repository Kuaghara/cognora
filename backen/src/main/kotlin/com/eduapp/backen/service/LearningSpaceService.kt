package com.eduapp.backen.service

import com.eduapp.backen.dto.request.SpaceCreateRequest
import com.eduapp.backen.dto.request.SpaceUpdateRequest
import com.eduapp.backen.dto.response.LearningSpaceResponse
import com.eduapp.backen.dto.response.SpaceDeleteResponse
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

@Service
class LearningSpaceService(
    private val userRepository: UserRepository,
    private val learningSpaceRepository: LearningSpaceRepository,
    private val clock: Clock
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun list(userId: Long): List<LearningSpaceResponse> {
        userRepository.ensureUser(userId)
        return learningSpaceRepository.listByUser(userId).map(::toResponse)
    }

    fun current(userId: Long): LearningSpaceResponse {
        userRepository.ensureUser(userId)
        val active = learningSpaceRepository.findActiveByUser(userId)
            ?: throw NoActiveSpaceException("NO_ACTIVE_SPACE: 当前用户没有激活的学习空间，请先选择或创建空间")
        return toResponse(active)
    }

    fun requireActiveSpaceId(userId: Long): Long {
        userRepository.ensureUser(userId)
        return learningSpaceRepository.findActiveByUser(userId)?.id
            ?: throw NoActiveSpaceException("NO_ACTIVE_SPACE: 当前用户没有激活的学习空间，请先选择或创建空间")
    }

    fun create(request: SpaceCreateRequest): LearningSpaceResponse {
        userRepository.ensureUser(request.userId)
        val name = normalizeName(request.name)
        val goal = normalizeGoal(request.goal)
        validateGoalWithExamDate(goal = goal, examDate = request.examDate)
        validateUniqueName(userId = request.userId, name = name, excludeId = null)

        val hasActive = learningSpaceRepository.findActiveByUser(request.userId) != null
        val row = learningSpaceRepository.create(
            userId = request.userId,
            name = name,
            goal = goal,
            examDate = request.examDate,
            activate = !hasActive
        )
        log.info(
            "space_create requestId={} userId={} spaceId={} autoActivated={}",
            RequestIdContext.get(),
            request.userId,
            row.id,
            !hasActive
        )
        return toResponse(row)
    }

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

    /**
     * 登录或注册后可调用：若用户没有可用空间，自动创建并激活默认空间。
     */
    fun ensureDefaultSpace(userId: Long): LearningSpaceResponse {
        userRepository.ensureUser(userId)
        return toResponse(ensureDefaultSpaceInternal(userId))
    }

    private fun ensureDefaultSpaceInternal(userId: Long): LearningSpaceRow {
        val existing = learningSpaceRepository.listByUser(userId)
        val active = existing.firstOrNull { it.isActive }
        if (active != null) return active

        if (existing.isNotEmpty()) {
            val activated = learningSpaceRepository.activateMostRecentlyUpdated(userId)
                ?: learningSpaceRepository.activate(existing.first().id, userId)
            if (activated != null) return activated
            return existing.first()
        }

        val defaultName = allocateDefaultName(userId)
        val created = learningSpaceRepository.create(
            userId = userId,
            name = defaultName,
            goal = null,
            examDate = null,
            activate = true
        )
        log.info(
            "space_default_created requestId={} userId={} spaceId={}",
            RequestIdContext.get(),
            userId,
            created.id
        )
        return created
    }

    private fun validateUniqueName(userId: Long, name: String, excludeId: Long?) {
        if (learningSpaceRepository.existsByName(userId = userId, name = name, excludeId = excludeId)) {
            throw BadRequestException("同一用户下学习空间名称不能重复")
        }
    }

    private fun allocateDefaultName(userId: Long): String {
        var index = 1
        while (true) {
            val candidate = if (index == 1) DEFAULT_SPACE_NAME else "$DEFAULT_SPACE_NAME$index"
            if (!learningSpaceRepository.existsByName(userId = userId, name = candidate, excludeId = null)) {
                return candidate
            }
            index += 1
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
        return LearningSpaceResponse(
            id = row.id,
            userId = row.userId,
            name = row.name,
            goal = row.goal,
            examDate = row.examDate?.toString(),
            daysToExam = daysToExam,
            isActive = row.isActive,
            createdAt = UtcDateTimeFormatter.format(row.createdAt),
            updatedAt = UtcDateTimeFormatter.format(row.updatedAt)
        )
    }

    companion object {
        private const val DEFAULT_SPACE_NAME = "默认学习空间"
    }
}
