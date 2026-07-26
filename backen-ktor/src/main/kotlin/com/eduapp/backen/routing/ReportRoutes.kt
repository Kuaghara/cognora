package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.GetWeeklyReportUseCase
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.reportRoutes() = route("/api/reports/weekly") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetWeeklyReportUseCase>()(uid).map { it.toResponse() })
    }
}
