package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank

data class PhotoAnalyzeRequest(
    @field:Min(1)
    val userId: Long,
    @field:NotBlank(message = "questionText cannot be blank")
    val questionText: String,
    @field:NotBlank(message = "ocrText cannot be blank")
    val ocrText: String,
    val standardAnswer: String? = null
)

data class ReciteAnalyzeRequest(
    @field:Min(1)
    val userId: Long,
    @field:NotBlank(message = "standardText cannot be blank")
    val standardText: String,
    @field:NotBlank(message = "asrText cannot be blank")
    val asrText: String
)

