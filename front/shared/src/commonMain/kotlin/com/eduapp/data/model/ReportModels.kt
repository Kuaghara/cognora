package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable data class WeeklyReport(val weekStart: String, val weekEnd: String, val totalProblems: Int, val correctProblems: Int, val totalRecites: Int, val avgReciteAccuracy: Double, val dailyStats: List<DailyStat>)
@Serializable data class DailyStat(val date: String, val problems: Int, val correctProblems: Int, val recites: Int, val avgReciteAccuracy: Double)
