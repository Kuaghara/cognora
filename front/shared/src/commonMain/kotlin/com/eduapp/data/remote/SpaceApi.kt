package com.eduapp.data.remote

import com.eduapp.data.model.SpaceActivateRequest
import com.eduapp.data.model.SpaceAssistantPersona
import com.eduapp.data.model.SpaceAssistantPersonaUpdateRequest
import com.eduapp.data.model.SpaceCreateRequest
import com.eduapp.data.model.SpaceCuratedContentItem
import com.eduapp.data.model.SpaceFeatureData
import com.eduapp.data.model.SpaceFeatureDataUpdateRequest
import com.eduapp.data.model.SpaceItem
import com.eduapp.data.model.SpaceTemplateOption
import com.eduapp.data.model.SpaceUpdateRequest
import com.eduapp.data.model.SpaceWorkspaceConfig
import com.eduapp.data.model.SpaceWorkspaceConfigUpdateRequest

class SpaceApi(private val httpClient: EduHttpClient) {
    suspend fun getSpaces(userId: Long): Result<List<SpaceItem>> = httpClient.get("/api/spaces?userId=$userId")

    suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> = httpClient.get("/api/spaces/current?userId=$userId")

    suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>> =
        httpClient.get("/api/spaces/templates?userId=$userId")

    suspend fun createSpace(request: SpaceCreateRequest): Result<SpaceItem> = httpClient.post("/api/spaces", request)

    suspend fun updateSpace(spaceId: Long, request: SpaceUpdateRequest): Result<SpaceItem> =
        httpClient.put("/api/spaces/$spaceId", request)

    suspend fun deleteSpace(spaceId: Long, userId: Long): Result<Unit> =
        httpClient.delete("/api/spaces/$spaceId?userId=$userId")

    suspend fun activateSpace(spaceId: Long, userId: Long): Result<Unit> =
        httpClient.post<SpaceActivateRequest, SpaceItem>("/api/spaces/$spaceId/activate", SpaceActivateRequest(userId))
            .fold(onSuccess = { Result.success(Unit) }, onFailure = { Result.failure(it) })

    suspend fun clearSpaceCountdown(spaceId: Long, userId: Long): Result<SpaceItem> =
        httpClient.deleteWithData("/api/spaces/$spaceId/countdown?userId=$userId")

    suspend fun getSpaceAssistantPersona(spaceId: Long, userId: Long): Result<SpaceAssistantPersona> =
        httpClient.get("/api/spaces/$spaceId/assistant-persona?userId=$userId")

    suspend fun updateSpaceAssistantPersona(
        spaceId: Long,
        request: SpaceAssistantPersonaUpdateRequest
    ): Result<SpaceAssistantPersona> = httpClient.put("/api/spaces/$spaceId/assistant-persona", request)

    suspend fun getSpaceWorkspaceConfig(spaceId: Long, userId: Long): Result<SpaceWorkspaceConfig> =
        httpClient.get("/api/spaces/$spaceId/workspace-config?userId=$userId")

    suspend fun updateSpaceWorkspaceConfig(
        spaceId: Long,
        request: SpaceWorkspaceConfigUpdateRequest
    ): Result<SpaceWorkspaceConfig> = httpClient.put("/api/spaces/$spaceId/workspace-config", request)

    suspend fun getSpaceFeatureData(spaceId: Long, userId: Long, featureCode: String): Result<SpaceFeatureData> =
        httpClient.get("/api/spaces/$spaceId/feature-data/$featureCode?userId=$userId")

    suspend fun updateSpaceFeatureData(
        spaceId: Long,
        featureCode: String,
        request: SpaceFeatureDataUpdateRequest
    ): Result<SpaceFeatureData> = httpClient.put("/api/spaces/$spaceId/feature-data/$featureCode", request)

    suspend fun getSpaceCuratedContent(spaceId: Long, userId: Long): Result<List<SpaceCuratedContentItem>> =
        httpClient.get("/api/spaces/$spaceId/curated-content?userId=$userId")
}
