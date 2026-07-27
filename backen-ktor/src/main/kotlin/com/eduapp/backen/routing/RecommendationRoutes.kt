package com.eduapp.backen.routing

import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.DeleteRecommendationUseCase
import com.eduapp.backen.domain.usecase.GenerateRecommendationsUseCase
import com.eduapp.backen.domain.usecase.GetRecommendationsUseCase
import com.eduapp.backen.domain.usecase.ListKnowledgeTagsUseCase
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import io.ktor.server.request.receive

@Serializable private data class RecommendGenerateReq(val userId: Long, val knowledgeTags: List<String> = emptyList(), val count: Int = 3)

/**
 * 推荐与知识点标签路由。
 *
 * ## 路由
 * - GET /api/recommendations — 获取推荐列表
 * - POST /api/recommendations/generate — 生成推荐
 * - DELETE /api/recommendations/{id} — 删除推荐
 * - GET /api/knowledge-tags — 获取知识点标签列表
 */
fun Route.recommendationRoutes() {
    get("/api/recommendations") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetRecommendationsUseCase>()(uid))
    }
    post("/api/recommendations/generate") {
        val r = call.receive<RecommendGenerateReq>()
        call.respondOk(call.di<GenerateRecommendationsUseCase>()(r.userId, r.knowledgeTags, r.count))
    }
    delete("/api/recommendations/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<DeleteRecommendationUseCase>()(uid, id))
    }
    get("/api/knowledge-tags") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<ListKnowledgeTagsUseCase>()(uid))
    }
}
