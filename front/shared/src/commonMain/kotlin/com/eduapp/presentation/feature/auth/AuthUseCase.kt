package com.eduapp.presentation.feature.auth

import com.eduapp.data.model.UserProfile
import com.eduapp.data.repository.AuthRepository

class AuthUseCase(private val repository: AuthRepository) {
    suspend fun login(username: String, password: String): Result<UserProfile> = repository.login(username, password)
    suspend fun register(username: String, password: String, displayName: String?, grade: String?): Result<UserProfile> = repository.register(username, password, displayName, grade)
}
