package com.eduapp.backen.exception

import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.HttpMediaTypeNotAcceptableException

@RestControllerAdvice
class GlobalExceptionHandler {
    private val log = LoggerFactory.getLogger(javaClass)

    @ExceptionHandler(AppException::class)
    fun handleAppException(ex: AppException): ResponseEntity<ApiResponse<Nothing>> {
        log.warn("Business error: code={}, message={}", ex.errorCode, ex.message)
        val status = when {
            ex.errorCode in 4000..4009 -> HttpStatus.BAD_REQUEST
            ex.errorCode in 4010..4019 -> HttpStatus.UNAUTHORIZED
            ex.errorCode in 4040..4049 -> HttpStatus.NOT_FOUND
            ex.errorCode == 5021 -> HttpStatus.GATEWAY_TIMEOUT
            ex.errorCode in listOf(5023, 5024) -> HttpStatus.SERVICE_UNAVAILABLE
            else -> HttpStatus.BAD_GATEWAY
        }
        return ResponseEntity.status(status).body(ApiResponseFactory.failure(ex.errorCode, ex.message))
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(ex: MethodArgumentNotValidException): ResponseEntity<ApiResponse<Nothing>> {
        val firstError = ex.bindingResult.fieldErrors.firstOrNull()?.defaultMessage ?: "Invalid request"
        return ResponseEntity.badRequest().body(ApiResponseFactory.failure(4001, firstError))
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolation(ex: ConstraintViolationException): ResponseEntity<ApiResponse<Nothing>> {
        val firstError = ex.constraintViolations.firstOrNull()?.message ?: "Invalid request"
        return ResponseEntity.badRequest().body(ApiResponseFactory.failure(4001, firstError))
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException::class)
    fun handleNotAcceptable(ex: HttpMediaTypeNotAcceptableException): ResponseEntity<ApiResponse<Nothing>> {
        log.warn("Not acceptable media type: {}", ex.message)
        return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE)
            .body(ApiResponseFactory.failure(4002, "请求的 Accept 类型不受支持，请使用 */* 或 text/event-stream"))
    }

    @ExceptionHandler(Exception::class)
    fun handleUnhandled(ex: Exception): ResponseEntity<ApiResponse<Nothing>> {
        log.error("Unhandled error", ex)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ApiResponseFactory.failure(5000, "Internal server error"))
    }
}

