package com.eduapp.data.remote

import com.eduapp.data.model.DeletePlanResponse
import com.eduapp.data.model.PlanCreateRequest
import com.eduapp.data.model.PlanPatchRequest
import com.eduapp.data.model.StudyPlanItem
import com.eduapp.data.model.WeekPlansResponse

class PlanApi(private val httpClient: EduHttpClient) {
    suspend fun getWeekPlans(userId: Long, weekStart: String): Result<WeekPlansResponse> =
        httpClient.get("/api/plans/week?userId=$userId&weekStart=$weekStart")

    suspend fun createPlan(request: PlanCreateRequest): Result<StudyPlanItem> = httpClient.post("/api/plans", request)

    suspend fun patchPlan(planId: Long, request: PlanPatchRequest): Result<StudyPlanItem> =
        httpClient.patch("/api/plans/$planId", request)

    suspend fun deletePlan(userId: Long, planId: Long): Result<DeletePlanResponse> =
        httpClient.deleteWithData("/api/plans/$planId?userId=$userId")
}
