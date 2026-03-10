package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class PlanCreateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:NotBlank(message = "planType cannot be blank")
    val planType: String,
    @field:NotBlank(message = "title cannot be blank")
    @field:Size(min = 1, max = 200, message = "title length must be between 1 and 200")
    val title: String,
    @field:NotNull(message = "startDate cannot be null")
    val startDate: LocalDate,
    @field:NotNull(message = "endDate cannot be null")
    val endDate: LocalDate,
    val isLongTerm: Boolean = false
)

data class PlanPatchRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    val planType: String? = null,
    @field:Size(min = 1, max = 200, message = "title length must be between 1 and 200")
    val title: String? = null,
    val startDate: LocalDate? = null,
    val endDate: LocalDate? = null,
    val isLongTerm: Boolean? = null,
    val status: String? = null
)
