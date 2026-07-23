package com.eduapp.data.repository

import com.eduapp.data.model.LoginRequest
import com.eduapp.data.model.RegisterRequest
import com.eduapp.data.model.UserProfile
import com.eduapp.data.remote.AuthApi

interface AuthRepository { suspend fun login(username: String, password: String): Result<UserProfile>; suspend fun register(username: String, password: String, displayName: String?, grade: String?): Result<UserProfile> }
class AuthRepositoryImpl(private val api: AuthApi) : AuthRepository {
    override suspend fun login(username: String, password: String) = api.login(LoginRequest(username, password))
    override suspend fun register(username: String, password: String, displayName: String?, grade: String?) = api.register(RegisterRequest(username, password, displayName, grade))
}
