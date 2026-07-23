package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable data class PlanCreateRequest(val userId: Long, val planType: String, val title: String, val startDate: String, val endDate: String, val isLongTerm: Boolean = false)
@Serializable data class PlanPatchRequest(val userId: Long, val planType: String? = null, val title: String? = null, val startDate: String? = null, val endDate: String? = null, val isLongTerm: Boolean? = null, val status: String? = null)
@Serializable data class StudyPlanItem(val id: Long, val userId: Long, val planType: String, val title: String, val startDate: String, val endDate: String, val isLongTerm: Boolean, val status: String, val createdAt: String, val updatedAt: String)
@Serializable data class WeekPlansResponse(val weekStart: String, val weekEnd: String, val tasks: List<StudyPlanItem>)
@Serializable data class DeletePlanResponse(val deleted: Boolean, val id: Long)
