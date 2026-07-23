package com.eduapp.data.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable data class SpaceItem(val id: Long = 0L, val userId: Long = 0L, val name: String = "", val templateType: String? = null, val title: String? = null, val description: String? = null, val goal: String? = null, val targetDate: String? = null, val targetExamDate: String? = null, val examDate: String? = null, val isActive: Boolean? = null, val createdAt: String? = null, val updatedAt: String? = null)
@Serializable data class SpaceTemplateOption(val code: String, val label: String, val defaultSpaceName: String, val description: String, val isPreset: Boolean)
@Serializable data class SpaceCreateRequest(val userId: Long, val name: String? = null, val templateType: String? = null, val goal: String? = null, val examDate: String? = null)
@Serializable data class SpaceUpdateRequest(val userId: Long, val name: String? = null, val goal: String? = null, val examDate: String? = null)
@Serializable data class SpaceActivateRequest(val userId: Long)
@Serializable data class SpaceAssistantPersona(val id: Long = 0L, val userId: Long = 0L, val spaceId: Long = 0L, val assistantName: String = "学习教练", val assistantAvatarKey: String = "coach", val assistantBio: String = "我会按你的学习节奏给出清晰可执行的建议，帮助你稳定推进目标。", val createdAt: String? = null, val updatedAt: String? = null)
@Serializable data class SpaceAssistantPersonaUpdateRequest(val userId: Long, val assistantName: String, val assistantAvatarKey: String, val assistantBio: String)
@Serializable data class SpaceWorkspaceAssistantCard(val title: String, val assistantName: String, val personaDescription: String, val quickAskEnabled: Boolean)
@Serializable data class SpaceWorkspaceConfig(val spaceId: Long, val primaryFeatures: List<String> = emptyList(), val secondaryFeatures: List<String> = emptyList(), val assistantCard: SpaceWorkspaceAssistantCard)
@Serializable data class SpaceWorkspaceConfigUpdateRequest(val userId: Long, val secondaryFeatures: List<String> = emptyList())
@Serializable data class SpaceFeatureData(val spaceId: Long, val featureCode: String, val payload: JsonElement? = null, val updatedAt: String? = null)
@Serializable data class SpaceFeatureDataUpdateRequest(val userId: Long, val payload: JsonElement? = null)
@Serializable data class SpaceCuratedContentItem(val id: Long, val spaceId: Long, val category: String, val title: String, val summary: String? = null, val content: String, val tags: List<String> = emptyList(), val sortOrder: Int = 0, val updatedAt: String)
