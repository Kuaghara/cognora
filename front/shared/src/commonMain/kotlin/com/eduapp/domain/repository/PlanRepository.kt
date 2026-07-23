package com.eduapp.domain.repository

import com.eduapp.data.model.DeletePlanResponse
import com.eduapp.data.model.PlanCreateRequest
import com.eduapp.data.model.PlanPatchRequest
import com.eduapp.data.model.StudyPlanItem
import com.eduapp.data.model.WeekPlansResponse

interface PlanRepository {
    suspend fun getWeekPlans(userId: Long, weekStart: String): Result<WeekPlansResponse>
    suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem>
    suspend fun patchPlan(planId: Long, request: PlanPatchRequest): Result<StudyPlanItem>
    suspend fun deletePlan(userId: Long, planId: Long): Result<DeletePlanResponse>
}
