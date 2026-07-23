package com.eduapp.presentation.feature.plan

import com.eduapp.data.remote.PlanApi

class PlanUseCase(private val planApi: PlanApi) {
    suspend fun getWeekPlans(userId: Long, weekStart: String) = planApi.getWeekPlans(userId, weekStart)
}
