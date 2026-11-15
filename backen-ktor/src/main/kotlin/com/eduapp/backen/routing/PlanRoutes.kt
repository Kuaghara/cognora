package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.PlanCreateRequest
import com.eduapp.backen.api.dto.PlanPatchRequest
import com.eduapp.backen.api.dto.WeekPlansResponse
import com.eduapp.backen.api.dto.toResponse
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.CreatePlanUseCase
import com.eduapp.backen.domain.usecase.DeletePlanUseCase
import com.eduapp.backen.domain.usecase.GetWeekPlansUseCase
import com.eduapp.backen.domain.usecase.PatchPlanUseCase
import io.ktor.server.request.receive
import io.ktor.server.routing.*
import java.time.LocalDate

/**
 * 学习计划路由：CRUD 与按周查询。
 *
 * ## 路由
 * - GET /api/plans/week — 获取周计划列表
 * - POST /api/plans — 创建计划
 * - PATCH /api/plans/{id} — 更新计划
 * - DELETE /api/plans/{id} — 删除计划
 */
fun Route.planRoutes() = route("/api/plans") {
    get("/week") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val rawStart = call.request.queryParameters["weekStart"] ?: ""
        val weekStart = rawStart.ifBlank { LocalDate.now().toString() }
        val weekEnd = runCatching { LocalDate.parse(weekStart).plusDays(6).toString() }.getOrDefault(weekStart)
        val tasks = call.di<GetWeekPlansUseCase>()(uid, weekStart).map { it.toResponse() }
        call.respondOk(WeekPlansResponse(weekStart, weekEnd, tasks))
    }
    post {
        val r = call.receive<PlanCreateRequest>()
        call.respondOk(call.di<CreatePlanUseCase>()(r.userId, r.planType, r.title, r.startDate, r.endDate, r.isLongTerm).toResponse())
    }
    patch("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<PlanPatchRequest>()
        call.respondOk(call.di<PatchPlanUseCase>()(id, r.userId, r.planType, r.title, r.startDate, r.endDate, r.isLongTerm, r.status).toResponse())
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(DeletedResponse(call.di<DeletePlanUseCase>()(uid, id), id))
    }
}
