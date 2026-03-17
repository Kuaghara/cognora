package com.eduapp.backen.service

import com.eduapp.backen.dto.request.PlanCreateRequest
import com.eduapp.backen.dto.request.PlanPatchRequest
import com.eduapp.backen.dto.response.DeletePlanResponse
import com.eduapp.backen.dto.response.StudyPlanResponse
import com.eduapp.backen.dto.response.TodaySummaryResponse
import com.eduapp.backen.dto.response.WeekPlansResponse
import com.eduapp.backen.exception.BadRequestException
import com.eduapp.backen.exception.ResourceNotFoundException
import com.eduapp.backen.repository.PlanRepository
import com.eduapp.backen.repository.StudyPlanRow
import com.eduapp.backen.repository.UserRepository
import com.eduapp.backen.util.RequestIdContext
import com.eduapp.backen.util.UtcDateTimeFormatter
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.DayOfWeek
import java.time.LocalDate

@Service
class PlanService(
    private val userRepository: UserRepository,
    private val learningSpaceService: LearningSpaceService,
    private val planRepository: PlanRepository
) {
    private val log = LoggerFactory.getLogger(javaClass)

    fun create(request: PlanCreateRequest): StudyPlanResponse {
        val startNs = System.nanoTime()
        userRepository.ensureUser(request.userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(request.userId)

        val normalized = normalizeCreateRequest(request)
        val row = planRepository.insert(
            userId = request.userId,
            spaceId = activeSpaceId,
            planType = normalized.planType,
            title = normalized.title,
            startDate = normalized.startDate,
            endDate = normalized.endDate,
            isLongTerm = normalized.isLongTerm,
            status = DEFAULT_STATUS,
            source = DEFAULT_SOURCE
        )
        log.info(
            "plan_create requestId={} userId={} spaceId={} planId={} durationMs={}",
            RequestIdContext.get(),
            request.userId,
            activeSpaceId,
            row.id,
            elapsedMs(startNs)
        )
        return toResponse(row)
    }

    fun listByDay(userId: Long, date: LocalDate): List<StudyPlanResponse> {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        return planRepository.findByDay(userId, activeSpaceId, date).map(::toResponse)
    }

    fun listByWeek(userId: Long, weekStart: LocalDate): WeekPlansResponse {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        if (weekStart.dayOfWeek != DayOfWeek.MONDAY) {
            throw BadRequestException("weekStart must be Monday")
        }
        val weekEnd = weekStart.plusDays(6)
        val tasks = planRepository.findByWeekOverlap(userId, activeSpaceId, weekStart, weekEnd).map(::toResponse)
        return WeekPlansResponse(
            weekStart = weekStart.toString(),
            weekEnd = weekEnd.toString(),
            tasks = tasks
        )
    }

    fun todaySummary(userId: Long, date: LocalDate): TodaySummaryResponse {
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        val weekStart = startOfWeek(date)
        val weekEnd = weekStart.plusDays(6)
        return TodaySummaryResponse(
            todayTaskCount = planRepository.countTodayTask(userId, activeSpaceId, date),
            activeLongTermCount = planRepository.countActiveLongTerm(userId, activeSpaceId, date),
            weekPlannedCount = planRepository.countWeekPlanned(userId, activeSpaceId, weekStart, weekEnd),
            todayCreatedCount = planRepository.countCreatedOnDate(userId, activeSpaceId, date)
        )
    }

    fun delete(userId: Long, planId: Long): DeletePlanResponse {
        val startNs = System.nanoTime()
        userRepository.ensureUser(userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(userId)
        val deleted = planRepository.deleteByIdAndUser(planId, userId, activeSpaceId)
        if (!deleted) {
            throw ResourceNotFoundException("计划不存在或无权限访问")
        }
        log.info(
            "plan_delete requestId={} userId={} spaceId={} planId={} durationMs={}",
            RequestIdContext.get(),
            userId,
            activeSpaceId,
            planId,
            elapsedMs(startNs)
        )
        return DeletePlanResponse(deleted = true, id = planId)
    }

    fun patch(planId: Long, request: PlanPatchRequest): StudyPlanResponse {
        val startNs = System.nanoTime()
        userRepository.ensureUser(request.userId)
        val activeSpaceId = learningSpaceService.requireActiveSpaceId(request.userId)

        val existing = planRepository.findByIdAndUser(planId, request.userId, activeSpaceId)
            ?: throw ResourceNotFoundException("计划不存在或无权限访问")

        val merged = mergePatch(existing, request)
        validateDateRange(merged.startDate, merged.endDate, merged.isLongTerm)

        val updated = planRepository.updateByIdAndUser(
            id = planId,
            userId = request.userId,
            spaceId = activeSpaceId,
            planType = merged.planType,
            title = merged.title,
            startDate = merged.startDate,
            endDate = merged.endDate,
            isLongTerm = merged.isLongTerm,
            status = merged.status
        ) ?: throw ResourceNotFoundException("计划不存在或无权限访问")

        log.info(
            "plan_patch requestId={} userId={} spaceId={} planId={} durationMs={}",
            RequestIdContext.get(),
            request.userId,
            activeSpaceId,
            planId,
            elapsedMs(startNs)
        )
        return toResponse(updated)
    }

    private fun normalizeCreateRequest(request: PlanCreateRequest): NormalizedPlanInput {
        val normalizedType = normalizePlanType(request.planType)
        val normalizedTitle = normalizeTitle(request.title)
        validateDateRange(request.startDate, request.endDate, request.isLongTerm)
        return NormalizedPlanInput(
            planType = normalizedType,
            title = normalizedTitle,
            startDate = request.startDate,
            endDate = request.endDate,
            isLongTerm = request.isLongTerm,
            status = DEFAULT_STATUS
        )
    }

    private fun mergePatch(existing: StudyPlanRow, request: PlanPatchRequest): NormalizedPlanInput {
        val mergedPlanType = request.planType?.let(::normalizePlanType) ?: existing.planType
        val mergedTitle = request.title?.let(::normalizeTitle) ?: existing.title
        val mergedStartDate = request.startDate ?: existing.startDate
        val mergedEndDate = request.endDate ?: existing.endDate
        val mergedIsLongTerm = request.isLongTerm ?: existing.isLongTerm
        val mergedStatus = request.status?.let(::normalizeStatus) ?: existing.status

        return NormalizedPlanInput(
            planType = mergedPlanType,
            title = mergedTitle,
            startDate = mergedStartDate,
            endDate = mergedEndDate,
            isLongTerm = mergedIsLongTerm,
            status = mergedStatus
        )
    }

    private fun normalizePlanType(raw: String): String {
        val value = raw.trim().uppercase()
        if (value !in SUPPORTED_PLAN_TYPES) {
            throw BadRequestException("planType is invalid, must be one of: ${SUPPORTED_PLAN_TYPES.joinToString(",")}")
        }
        return value
    }

    private fun normalizeStatus(raw: String): String {
        val value = raw.trim().uppercase()
        if (value !in SUPPORTED_STATUS) {
            throw BadRequestException("status is invalid, must be one of: ${SUPPORTED_STATUS.joinToString(",")}")
        }
        return value
    }

    private fun normalizeTitle(raw: String): String {
        val value = raw.trim()
        if (value.isBlank()) {
            throw BadRequestException("title cannot be blank")
        }
        if (value.length > 200) {
            throw BadRequestException("title length must be between 1 and 200")
        }
        return value
    }

    private fun validateDateRange(startDate: LocalDate, endDate: LocalDate, isLongTerm: Boolean) {
        if (startDate.isAfter(endDate)) {
            throw BadRequestException("startDate must be <= endDate")
        }
        if (!isLongTerm && startDate != endDate) {
            throw BadRequestException("non-long-term plan must have startDate == endDate")
        }
    }

    private fun startOfWeek(date: LocalDate): LocalDate {
        val shift = date.dayOfWeek.value - 1
        return date.minusDays(shift.toLong())
    }

    private fun toResponse(row: StudyPlanRow): StudyPlanResponse = StudyPlanResponse(
        id = row.id,
        userId = row.userId,
        planType = row.planType,
        title = row.title,
        startDate = row.startDate.toString(),
        endDate = row.endDate.toString(),
        isLongTerm = row.isLongTerm,
        status = row.status,
        createdAt = UtcDateTimeFormatter.format(row.createdAt),
        updatedAt = UtcDateTimeFormatter.format(row.updatedAt)
    )

    private fun elapsedMs(startNs: Long): Long = (System.nanoTime() - startNs) / 1_000_000

    companion object {
        private val SUPPORTED_PLAN_TYPES = setOf("RECITE", "PHOTO", "REVIEW")
        private val SUPPORTED_STATUS = setOf("PENDING", "COMPLETED", "CANCELLED")
        private const val DEFAULT_STATUS = "PENDING"
        private const val DEFAULT_SOURCE = "MANUAL"
    }

    private data class NormalizedPlanInput(
        val planType: String,
        val title: String,
        val startDate: LocalDate,
        val endDate: LocalDate,
        val isLongTerm: Boolean,
        val status: String
    )
}
