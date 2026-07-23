package com.eduapp.data.remote

import com.eduapp.data.model.LoginRequest
import com.eduapp.data.model.ProfileUpdateRequest
import com.eduapp.data.model.RegisterRequest
import com.eduapp.data.model.UserProfile

class AuthApi(private val httpClient: EduHttpClient) {
    suspend fun register(request: RegisterRequest): Result<UserProfile> = httpClient.post("/api/auth/register", request)

    suspend fun login(request: LoginRequest): Result<UserProfile> = httpClient.post("/api/auth/login", request)

    suspend fun updateProfile(request: ProfileUpdateRequest): Result<UserProfile> =
        httpClient.patch("/api/auth/profile", request)
}
