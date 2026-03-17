package com.eduapp.backen.dto.request

import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class SpaceCreateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:NotBlank(message = "name cannot be blank")
    @field:Size(max = 128, message = "name length must be <= 128")
    val name: String,
    @field:Size(max = 255, message = "goal length must be <= 255")
    val goal: String? = null,
    val examDate: LocalDate? = null
)

data class SpaceUpdateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:Size(max = 128, message = "name length must be <= 128")
    val name: String? = null,
    @field:Size(max = 255, message = "goal length must be <= 255")
    val goal: String? = null,
    val examDate: LocalDate? = null
)

data class SpaceActivateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long
)

data class SpaceAssistantPersonaUpdateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:NotBlank(message = "assistantName cannot be blank")
    @field:Size(max = 64, message = "assistantName length must be <= 64")
    val assistantName: String,
    @field:NotBlank(message = "assistantAvatarKey cannot be blank")
    @field:Size(max = 64, message = "assistantAvatarKey length must be <= 64")
    val assistantAvatarKey: String,
    @field:NotBlank(message = "tone cannot be blank")
    @field:Size(max = 32, message = "tone length must be <= 32")
    val tone: String,
    @field:NotBlank(message = "responseStyle cannot be blank")
    @field:Size(max = 32, message = "responseStyle length must be <= 32")
    val responseStyle: String,
    val proactivePlan: Boolean = true
)

data class SpaceWorkspaceConfigUpdateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    val secondaryFeatures: List<String> = emptyList()
)
