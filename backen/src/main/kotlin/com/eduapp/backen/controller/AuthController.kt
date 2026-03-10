package com.eduapp.backen.controller

import com.eduapp.backen.config.SessionProperties
import com.eduapp.backen.dto.request.LoginRequest
import com.eduapp.backen.dto.request.RegisterRequest
import com.eduapp.backen.dto.request.UpdateProfileRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.AuthUserResponse
import com.eduapp.backen.service.AuthService
import com.eduapp.backen.service.RequestAccessValidator
import com.eduapp.backen.service.SessionTokenService
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import org.springframework.http.ResponseEntity
import org.springframework.validation.annotation.Validated
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.PatchMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

@RestController
@Validated
@RequestMapping("/api/auth")
class AuthController(
    private val authService: AuthService,
    private val sessionProperties: SessionProperties,
    private val sessionTokenService: SessionTokenService,
    private val requestAccessValidator: RequestAccessValidator
) {
    @PostMapping("/register")
    fun register(@Valid @RequestBody request: RegisterRequest): ResponseEntity<ApiResponse<AuthUserResponse>> {
        val user = authService.register(request)
        val response = ApiResponseFactory.success(user)
        if (!sessionProperties.enabled) return ResponseEntity.ok(response)

        val token = sessionTokenService.issueToken(user.userId)
        return ResponseEntity.ok()
            .header(sessionProperties.headerName, token)
            .body(response)
    }

    @PostMapping("/login")
    fun login(@Valid @RequestBody request: LoginRequest): ResponseEntity<ApiResponse<AuthUserResponse>> {
        val user = authService.login(request)
        val response = ApiResponseFactory.success(user)
        if (!sessionProperties.enabled) return ResponseEntity.ok(response)

        val token = sessionTokenService.issueToken(user.userId)
        return ResponseEntity.ok()
            .header(sessionProperties.headerName, token)
            .body(response)
    }

    @GetMapping("/profile")
    fun profile(
        @RequestParam @Min(1, message = "userId must be >= 1") userId: Long,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<AuthUserResponse> {
        requestAccessValidator.validateUserAccess(userId, sessionToken)
        return ApiResponseFactory.success(authService.profile(userId))
    }

    @PatchMapping("/profile")
    fun updateProfile(
        @Valid @RequestBody request: UpdateProfileRequest,
        @RequestHeader(name = "X-Session-Token", required = false) sessionToken: String?
    ): ApiResponse<AuthUserResponse> {
        requestAccessValidator.validateUserAccess(request.userId, sessionToken)
        return ApiResponseFactory.success(authService.updateProfile(request))
    }
}
