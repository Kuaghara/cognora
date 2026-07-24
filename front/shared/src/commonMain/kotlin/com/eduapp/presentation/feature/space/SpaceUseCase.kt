package com.eduapp.presentation.feature.space

import com.eduapp.data.model.SpaceCreateRequest
import com.eduapp.data.remote.SpaceApi

class SpaceUseCase(private val spaceApi: SpaceApi) {
    suspend fun getSpaces(userId: Long) = spaceApi.getSpaces(userId)
    suspend fun getCurrentSpace(userId: Long) = spaceApi.getCurrentSpace(userId)
    suspend fun getTemplates(userId: Long) = spaceApi.getSpaceTemplates(userId)
    suspend fun activateSpace(id: Long, userId: Long) = spaceApi.activateSpace(id, userId)
    suspend fun createSpace(userId: Long, name: String, template: String?, goal: String?, examDate: String?) =
        spaceApi.createSpace(SpaceCreateRequest(userId = userId, name = name, templateType = template, goal = goal, examDate = examDate))
    suspend fun deleteSpace(id: Long, userId: Long) = spaceApi.deleteSpace(id, userId)
}
