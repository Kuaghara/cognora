package com.eduapp.backen.exception

open class AppException(
    val errorCode: Int,
    override val message: String
) : RuntimeException(message)

class BadRequestException(message: String) : AppException(4000, message)

class UnauthorizedException(message: String) : AppException(4010, message)

class ResourceNotFoundException(message: String) : AppException(4040, message)

class NoActiveSpaceException(message: String) : AppException(4091, message)

class ExternalServiceException(message: String) : AppException(5020, message)

class ExternalTimeoutException(message: String) : AppException(5021, message)

class ExternalAuthException(message: String) : AppException(5022, message)

class ExternalNetworkException(message: String) : AppException(5023, message)

class ExternalUnavailableException(message: String) : AppException(5024, message)

