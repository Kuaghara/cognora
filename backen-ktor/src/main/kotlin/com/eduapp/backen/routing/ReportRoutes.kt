package com.eduapp.backen.routing

import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import org.koin.ktor.ext.getKoin
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.reportRoutes() {
    route("/api/reports/weekly") {
        get {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetWeeklyReportUseCase>().invoke(userId))
        }
    }
}
