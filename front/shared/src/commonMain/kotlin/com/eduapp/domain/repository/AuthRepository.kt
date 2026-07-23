package com.eduapp.domain.repository

import com.eduapp.data.model.LoginRequest
import com.eduapp.data.model.ProfileUpdateRequest
import com.eduapp.data.model.RegisterRequest
import com.eduapp.domain.model.User

interface AuthRepository {
    suspend fun login(request: LoginRequest): Result<User>
    suspend fun register(request: RegisterRequest): Result<User>
    suspend fun updateProfile(request: ProfileUpdateRequest): Result<User>
}
