package com.eduapp.backen.dto.request

import com.fasterxml.jackson.databind.JsonNode
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalDate

data class SpaceCreateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    @field:Size(max = 128, message = "name length must be <= 128")
    val name: String? = null,
    @field:Pattern(
        regexp = "(?i)^(POSTGRAD|CET|CUSTOM)$",
        message = "templateType must be one of POSTGRAD/CET/CUSTOM"
    )
    val templateType: String? = null,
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
    @field:Pattern(
        regexp = "^[\\u4e00-\\u9fa5A-Za-z0-9]{2,16}$",
        message = "assistantName must be 2-16 chars and contain only Chinese/English letters or digits"
    )
    val assistantName: String,
    @field:NotBlank(message = "assistantAvatarKey cannot be blank")
    @field:Size(max = 64, message = "assistantAvatarKey length must be <= 64")
    val assistantAvatarKey: String,
    @field:NotBlank(message = "assistantBio cannot be blank")
    @field:Size(min = 20, max = 100, message = "assistantBio length must be in [20,100]")
    val assistantBio: String
)

data class SpaceWorkspaceConfigUpdateRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    val secondaryFeatures: List<String> = emptyList()
)

data class SpaceFeatureDataUpsertRequest(
    @field:Min(1, message = "userId must be >= 1")
    val userId: Long,
    val payload: JsonNode? = null
)
