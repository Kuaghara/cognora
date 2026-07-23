package com.eduapp.domain.repository

import com.eduapp.data.model.SpaceAssistantPersona
import com.eduapp.data.model.SpaceAssistantPersonaUpdateRequest
import com.eduapp.data.model.SpaceCreateRequest
import com.eduapp.data.model.SpaceCuratedContentItem
import com.eduapp.data.model.SpaceFeatureData
import com.eduapp.data.model.SpaceFeatureDataUpdateRequest
import com.eduapp.data.model.SpaceTemplateOption
import com.eduapp.data.model.SpaceUpdateRequest
import com.eduapp.data.model.SpaceWorkspaceConfig
import com.eduapp.data.model.SpaceWorkspaceConfigUpdateRequest
import com.eduapp.domain.model.LearningSpace

interface SpaceRepository {
    suspend fun getSpaces(userId: Long): Result<List<LearningSpace>>
    suspend fun getCurrentSpace(userId: Long): Result<LearningSpace>
    suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>>
    suspend fun createSpace(request: SpaceCreateRequest): Result<LearningSpace>
    suspend fun updateSpace(spaceId: Long, request: SpaceUpdateRequest): Result<LearningSpace>
    suspend fun deleteSpace(spaceId: Long, userId: Long): Result<Unit>
    suspend fun activateSpace(spaceId: Long, userId: Long): Result<Unit>
    suspend fun clearSpaceCountdown(spaceId: Long, userId: Long): Result<LearningSpace>
    suspend fun getAssistantPersona(spaceId: Long, userId: Long): Result<SpaceAssistantPersona>
    suspend fun updateAssistantPersona(spaceId: Long, request: SpaceAssistantPersonaUpdateRequest): Result<SpaceAssistantPersona>
    suspend fun getWorkspaceConfig(spaceId: Long, userId: Long): Result<SpaceWorkspaceConfig>
    suspend fun updateWorkspaceConfig(spaceId: Long, request: SpaceWorkspaceConfigUpdateRequest): Result<SpaceWorkspaceConfig>
    suspend fun getFeatureData(spaceId: Long, userId: Long, featureCode: String): Result<SpaceFeatureData>
    suspend fun updateFeatureData(spaceId: Long, featureCode: String, request: SpaceFeatureDataUpdateRequest): Result<SpaceFeatureData>
    suspend fun getCuratedContent(spaceId: Long, userId: Long): Result<List<SpaceCuratedContentItem>>
}
