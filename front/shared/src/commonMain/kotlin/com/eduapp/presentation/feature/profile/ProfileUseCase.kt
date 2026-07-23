package com.eduapp.presentation.feature.profile

import com.eduapp.data.remote.AuthApi
import com.eduapp.data.model.ProfileUpdateRequest
import com.eduapp.data.model.UserProfile

class ProfileUseCase(private val authApi: AuthApi) {
    suspend fun updateProfile(request: ProfileUpdateRequest): Result<UserProfile> =
        authApi.updateProfile(request)
}
