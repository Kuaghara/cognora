package com.eduapp.backen.exception

open class AppException(
    val errorCode: Int,
    override val message: String
) : RuntimeException(message)

class BadRequestException(message: String) : AppException(4000, message)

class ExternalServiceException(message: String) : AppException(5020, message)

