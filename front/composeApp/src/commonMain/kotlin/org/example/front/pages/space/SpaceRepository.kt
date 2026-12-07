package org.example.front.pages.space

import org.example.front.model.SpaceAssistantPersona
import org.example.front.model.SpaceAssistantPersonaUpdateRequest
import org.example.front.model.SpaceCreateRequest
import org.example.front.model.SpaceItem
import org.example.front.model.SpaceTemplateOption
import org.example.front.model.SpaceUpdateRequest
import org.example.front.model.SpaceWorkspaceConfig
import org.example.front.model.SpaceWorkspaceConfigUpdateRequest
import org.example.front.network.EduApiClient

interface SpaceRepository {
    suspend fun getSpaces(userId: Long): Result<List<SpaceItem>>
    suspend fun getCurrentSpace(userId: Long): Result<SpaceItem>
    suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>>
    suspend fun getAssistantPersona(spaceId: Long, userId: Long): Result<SpaceAssistantPersona>
    suspend fun getWorkspaceConfig(spaceId: Long, userId: Long): Result<SpaceWorkspaceConfig>
    suspend fun activateSpace(spaceId: Long, userId: Long): Result<Unit>
    suspend fun createSpace(request: SpaceCreateRequest): Result<SpaceItem>
    suspend fun updateSpace(id: Long, request: SpaceUpdateRequest): Result<SpaceItem>
    suspend fun deleteSpace(spaceId: Long, userId: Long): Result<Unit>
    suspend fun updateAssistantPersona(
        spaceId: Long,
        request: SpaceAssistantPersonaUpdateRequest
    ): Result<SpaceAssistantPersona>

    suspend fun updateWorkspaceConfig(
        spaceId: Long,
        request: SpaceWorkspaceConfigUpdateRequest
    ): Result<SpaceWorkspaceConfig>

    fun isNoActiveSpaceError(error: Throwable?): Boolean
}

class NetworkSpaceRepository(
    private val apiClient: EduApiClient
) : SpaceRepository {
    override suspend fun getSpaces(userId: Long): Result<List<SpaceItem>> =
        apiClient.getSpaces(userId)

    override suspend fun getCurrentSpace(userId: Long): Result<SpaceItem> =
        apiClient.getCurrentSpace(userId)

    override suspend fun getSpaceTemplates(userId: Long): Result<List<SpaceTemplateOption>> =
        apiClient.getSpaceTemplates(userId)

    override suspend fun getAssistantPersona(
        spaceId: Long,
        userId: Long
    ): Result<SpaceAssistantPersona> =
        apiClient.getSpaceAssistantPersona(spaceId = spaceId, userId = userId)

    override suspend fun getWorkspaceConfig(
        spaceId: Long,
        userId: Long
    ): Result<SpaceWorkspaceConfig> =
        apiClient.getSpaceWorkspaceConfig(spaceId = spaceId, userId = userId)

    override suspend fun activateSpace(spaceId: Long, userId: Long): Result<Unit> =
        apiClient.activateSpace(id = spaceId, userId = userId)

    override suspend fun createSpace(request: SpaceCreateRequest): Result<SpaceItem> =
        apiClient.createSpace(request)

    override suspend fun updateSpace(id: Long, request: SpaceUpdateRequest): Result<SpaceItem> =
        apiClient.updateSpace(id = id, request = request)

    override suspend fun deleteSpace(spaceId: Long, userId: Long): Result<Unit> =
        apiClient.deleteSpace(id = spaceId, userId = userId)

    override suspend fun updateAssistantPersona(
        spaceId: Long,
        request: SpaceAssistantPersonaUpdateRequest
    ): Result<SpaceAssistantPersona> =
        apiClient.updateSpaceAssistantPersona(spaceId = spaceId, request = request)

    override suspend fun updateWorkspaceConfig(
        spaceId: Long,
        request: SpaceWorkspaceConfigUpdateRequest
    ): Result<SpaceWorkspaceConfig> =
        apiClient.updateSpaceWorkspaceConfig(spaceId = spaceId, request = request)

    override fun isNoActiveSpaceError(error: Throwable?): Boolean =
        apiClient.isNoActiveSpaceError(error)
}
