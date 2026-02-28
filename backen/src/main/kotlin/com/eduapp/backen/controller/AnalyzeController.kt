package com.eduapp.backen.controller

import com.eduapp.backen.dto.request.PhotoAnalyzeRequest
import com.eduapp.backen.dto.request.ReciteAnalyzeRequest
import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import com.eduapp.backen.dto.response.PhotoAnalyzeResponse
import com.eduapp.backen.dto.response.ReciteAnalyzeResponse
import com.eduapp.backen.service.AnalyzeService
import jakarta.validation.Valid
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/analyze")
class AnalyzeController(
    private val analyzeService: AnalyzeService
) {
    @PostMapping("/photo")
    fun analyzePhoto(@Valid @RequestBody request: PhotoAnalyzeRequest): ApiResponse<PhotoAnalyzeResponse> {
        return ApiResponseFactory.success(analyzeService.analyzePhoto(request))
    }

    @PostMapping("/recite")
    fun analyzeRecite(@Valid @RequestBody request: ReciteAnalyzeRequest): ApiResponse<ReciteAnalyzeResponse> {
        return ApiResponseFactory.success(analyzeService.analyzeRecite(request))
    }
}

