package com.eduapp.backen.api.dto

import kotlinx.serialization.Serializable

/** 统一响应信封。所有 HTTP 响应由 ApiResponsePlugin 包装成该结构。 */
@Serializable
data class ApiResponse<T>(
    val code: Int,
    val message: String,
    val data: T? = null,
    val requestId: String,
    val timestamp: String
)
