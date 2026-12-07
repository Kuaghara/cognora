package org.example.front.pages.plan

import org.example.front.model.PlanCreateRequest
import org.example.front.model.PlanPatchRequest
import org.example.front.model.SpaceItem
import org.example.front.model.StudyPlanItem
import org.example.front.model.WeekPlansResponse
import org.example.front.network.EduApiClient

internal interface PlanRepository {
    suspend fun getWeekPlans(userId: Long, weekStart: String): Result<WeekPlansResponse>
    suspend fun getCurrentSpace(userId: Long): Result<SpaceItem>
    suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem>
    suspend fun updatePlan(planId: Long, request: PlanPatchRequest): Result<StudyPlanItem>
    suspend fun deletePlanTask(userId: Long, taskId: Long): Result<Unit>
    suspend fun updateSpaceCountdown(
        spaceId: Long,
        userId: Long,
        targetDate: String,
        goal: String
    ): Result<SpaceItem>

    suspend fun clearSpaceCountdown(spaceId: Long, userId: Long): Result<Unit>
}

internal class NetworkPlanRepository(
    private val apiClient: EduApiClient
) : PlanRepository {
    override suspend fun getWeekPlans(
        userId: Long,
        weekStart: String
    ): Result<WeekPlansResponse> {
        return apiClient.getWeekPlans(userId = userId, weekStart = weekStart)
    }

    override suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> {
        return apiClient.getCurrentSpace(userId)
    }

    override suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem> {
        return apiClient.createPlan(request)
    }

    override suspend fun updatePlan(
        planId: Long,
        request: PlanPatchRequest
    ): Result<StudyPlanItem> {
        return apiClient.patchPlan(planId = planId, request = request)
    }

    override suspend fun deletePlanTask(userId: Long, taskId: Long): Result<Unit> {
        return apiClient.deletePlanTask(userId = userId, taskId = taskId).mapCatching { response ->
            check(response.deleted) { "计划删除失败" }
        }
    }

    override suspend fun updateSpaceCountdown(
        spaceId: Long,
        userId: Long,
        targetDate: String,
        goal: String
    ): Result<SpaceItem> {
        return apiClient.updateSpace(
            id = spaceId,
            userId = userId,
            goal = goal,
            targetDate = targetDate
        )
    }

    override suspend fun clearSpaceCountdown(
        spaceId: Long,
        userId: Long
    ): Result<Unit> {
        return apiClient.clearSpaceCountdown(id = spaceId, userId = userId).map { }
    }
}
