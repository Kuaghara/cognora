package com.eduapp.data.model

import kotlinx.serialization.Serializable

@Serializable
data class ApiEnvelope<T>(
    val code: Int,
    val message: String,
    val data: T? = null,
    val requestId: String,
    val timestamp: String,
)
