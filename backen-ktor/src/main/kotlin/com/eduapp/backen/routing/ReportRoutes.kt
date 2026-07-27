package com.eduapp.backen.routing

import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.GetWeeklyReportUseCase
import io.ktor.server.routing.*

/**
 * 学习周报路由。
 *
 * ## 路由
 * - GET /api/reports/weekly — 获取用户周报
 */
fun Route.reportRoutes() = route("/api/reports/weekly") {
    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetWeeklyReportUseCase>()(uid))
    }
}
