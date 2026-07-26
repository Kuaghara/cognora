package com.eduapp.backen.api.dto

import kotlinx.serialization.Serializable

/** 统一响应信封。所有成功响应经 routing 层 respondOk() 包装成该结构。 */
@Serializable
data class ApiResponse<T>(
    val code: Int,
    val message: String,
    val data: T? = null,
    val requestId: String,
    val timestamp: String
)
