package com.eduapp.backen.dto.response

import com.fasterxml.jackson.databind.JsonNode

data class LearningSpaceResponse(
    val id: Long,
    val userId: Long,
    val name: String,
    val templateType: String,
    val goal: String?,
    val examDate: String?,
    val daysToExam: Long?,
    val isActive: Boolean,
    val createdAt: String,
    val updatedAt: String
)

data class SpaceDeleteResponse(
    val deleted: Boolean,
    val id: Long
)

data class SpaceTemplateOptionResponse(
    val code: String,
    val label: String,
    val defaultSpaceName: String,
    val description: String,
    val isPreset: Boolean
)

data class SpaceAssistantPersonaResponse(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val assistantName: String,
    val assistantAvatarKey: String,
    val assistantBio: String,
    val createdAt: String,
    val updatedAt: String
)

data class SpaceWorkspaceConfigResponse(
    val spaceId: Long,
    val primaryFeatures: List<String>,
    val secondaryFeatures: List<String>,
    val assistantCard: SpaceWorkspaceAssistantCardResponse
)

data class SpaceWorkspaceAssistantCardResponse(
    val title: String,
    val assistantName: String,
    val personaDescription: String,
    val quickAskEnabled: Boolean
)

data class SpaceCuratedContentItemResponse(
    val id: Long,
    val spaceId: Long,
    val category: String,
    val title: String,
    val summary: String?,
    val content: String,
    val tags: List<String>,
    val sortOrder: Int,
    val updatedAt: String
)

data class SpaceFeatureDataResponse(
    val spaceId: Long,
    val featureCode: String,
    val payload: JsonNode? = null,
    val updatedAt: String? = null
)
