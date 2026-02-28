package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.LoginRequest
import com.eduapp.backen.dto.request.RegisterRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.AuthUserResponse
import com.eduapp.backen.service.AuthService
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/api/auth")
class AuthController(
    private val authService: AuthService
) {
    @PostMapping("/register")
    fun register(@Valid @RequestBody request: RegisterRequest): ApiResponse<AuthUserResponse> {
        return ApiResponseFactory.success(authService.register(request))
    }

    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): ApiResponse<AuthUserResponse> {
        return ApiResponseFactory.success(authService.login(request))
    }

    @GetMapping("/profile")
    fun profile(@RequestParam @Min(1, message = "userId must be >= 1") userId: Long): ApiResponse<AuthUserResponse> {
        return ApiResponseFactory.success(authService.profile(userId))
    }
}

