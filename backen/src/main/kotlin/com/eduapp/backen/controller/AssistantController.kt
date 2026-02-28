package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.AssistantChatRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.AssistantChatResponse
import com.eduapp.backen.service.AssistantService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/assistant")
class AssistantController(
    private val assistantService: AssistantService
) {
    @PostMapping("/chat")
    fun chat(@Valid @RequestBody request: AssistantChatRequest): ApiResponse<AssistantChatResponse> {
        return ApiResponseFactory.success(assistantService.chat(request))
    }
}
