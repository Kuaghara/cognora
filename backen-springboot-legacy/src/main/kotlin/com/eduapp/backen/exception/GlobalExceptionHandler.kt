package com.eduapp.backen.exception

import com.eduapp.backen.dto.response.ApiResponse
import com.eduapp.backen.dto.response.ApiResponseFactory
import jakarta.validation.ConstraintViolationException
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.http.converter.HttpMessageNotReadableException
import org.springframework.web.HttpMediaTypeNotAcceptableException
import org.springframework.web.bind.MethodArgumentNotValidException
import org.springframework.web.bind.annotation.ExceptionHandler
import org.springframework.web.bind.annotation.RestControllerAdvice
import org.springframework.web.context.request.async.AsyncRequestNotUsableException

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
            ex.errorCode in 4090..4099 -> HttpStatus.CONFLICT
            ex.errorCode == 5021 -> HttpStatus.GATEWAY_TIMEOUT
            ex.errorCode in listOf(5023, 5024) -> HttpStatus.SERVICE_UNAVAILABLE
            else -> HttpStatus.BAD_GATEWAY
        }
        return ResponseEntity.status(status).body(ApiResponseFactory.failure(ex.errorCode, ex.message))
    }

    @ExceptionHandler(MethodArgumentNotValidException::class)
    fun handleValidation(ex: MethodArgumentNotValidException): ResponseEntity<ApiResponse<Nothing>> {
        val firstError = ex.bindingResult.fieldErrors.firstOrNull()?.defaultMessage
            ?: "\u8bf7\u6c42\u53c2\u6570\u4e0d\u5408\u6cd5"
        return ResponseEntity.badRequest().body(ApiResponseFactory.failure(4001, firstError))
    }

    @ExceptionHandler(ConstraintViolationException::class)
    fun handleConstraintViolation(ex: ConstraintViolationException): ResponseEntity<ApiResponse<Nothing>> {
        val firstError = ex.constraintViolations.firstOrNull()?.message
            ?: "\u8bf7\u6c42\u53c2\u6570\u4e0d\u5408\u6cd5"
        return ResponseEntity.badRequest().body(ApiResponseFactory.failure(4001, firstError))
    }

    @ExceptionHandler(HttpMessageNotReadableException::class)
    fun handleNotReadable(ex: HttpMessageNotReadableException): ResponseEntity<ApiResponse<Nothing>> {
        log.warn("Invalid JSON body: {}", ex.message)
        return ResponseEntity.badRequest()
            .body(ApiResponseFactory.failure(4001, "\u8bf7\u6c42\u4f53 JSON \u683c\u5f0f\u9519\u8bef\uff0c\u8bf7\u68c0\u67e5\u53cc\u5f15\u53f7\u548c\u8f6c\u4e49\u7b26"))
    }

    @ExceptionHandler(HttpMediaTypeNotAcceptableException::class)
    fun handleNotAcceptable(ex: HttpMediaTypeNotAcceptableException): ResponseEntity<ApiResponse<Nothing>> {
        log.warn("Not acceptable media type: {}", ex.message)
        return ResponseEntity.status(HttpStatus.NOT_ACCEPTABLE)
            .body(
                ApiResponseFactory.failure(
                    4002,
                    "\u8bf7\u6c42\u7684 Accept \u7c7b\u578b\u4e0d\u53d7\u652f\u6301\uff0c\u8bf7\u4f7f\u7528 */* \u6216 text/event-stream"
                )
            )
    }

    @ExceptionHandler(AsyncRequestNotUsableException::class)
    fun handleAsyncRequestClosed(ex: AsyncRequestNotUsableException): ResponseEntity<Void> {
        log.info("Async request closed by client: {}", ex.message)
        return ResponseEntity.status(HttpStatus.NO_CONTENT).build()
    }

    @ExceptionHandler(Exception::class)
    fun handleUnhandled(ex: Exception): ResponseEntity<ApiResponse<Nothing>> {
        log.error("Unhandled error", ex)
        return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
            .body(ApiResponseFactory.failure(5000, "\u7cfb\u7edf\u5f02\u5e38\uff0c\u8bf7\u7a0d\u540e\u91cd\u8bd5"))
    }
}
