package com.eduapp.backen.dto.response

data class LearningSpaceResponse(
    val id: Long,
    val userId: Long,
    val name: String,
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

data class SpaceAssistantPersonaResponse(
    val id: Long,
    val userId: Long,
    val spaceId: Long,
    val assistantName: String,
    val assistantAvatarKey: String,
    val tone: String,
    val responseStyle: String,
    val proactivePlan: Boolean,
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
