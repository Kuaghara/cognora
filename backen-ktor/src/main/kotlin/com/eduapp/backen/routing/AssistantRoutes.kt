package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.AssistantChatRequest
import com.eduapp.backen.api.dto.AssistantHistoryEntry
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.repository.AssistantHistoryRepository
import com.eduapp.backen.domain.repository.SpaceRepository
import com.eduapp.backen.integration.ai.assistant.AssistantOrchestrator
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 多智能体助手路由：对话与历史记录。
 *
 * ## 路由
 * - GET /api/assistant/history — 获取最近对话历史
 * - POST /api/assistant/chat — 同步多智能体对话
 * - POST /api/assistant/chat/stream — SSE 流式多智能体对话
 */
fun Route.assistantRoutes() = route("/api/assistant") {
    // 历史记录（最近 10 条，时间正序）
    get("/history") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val items = withContext(Dispatchers.IO) {
            call.di<AssistantHistoryRepository>().findRecentByUser(uid, 10).map { AssistantHistoryEntry(it.role, it.content) }
        }
        call.respondOk(items)
    }

    // 同步多智能体对话
    post("/chat") {
        val r = call.receive<AssistantChatRequest>()
        val orchestrator = call.di<AssistantOrchestrator>()
        val spaces = call.di<SpaceRepository>()
        val resp = withContext(Dispatchers.IO) {
            val spaceId = spaces.findActiveByUser(r.userId)?.id
            orchestrator.chat(r.userId, spaceId, r.message, r.history.map { it.role to it.content }, persistHistory = true, useStoredHistory = true)
        }
        call.respondOk(resp)
    }

    // SSE 流式多智能体对话
    post("/chat/stream") {
        val r = call.receive<AssistantChatRequest>()
        val orchestrator = call.di<AssistantOrchestrator>()
        val spaceId = withContext(Dispatchers.IO) { call.di<SpaceRepository>().findActiveByUser(r.userId)?.id }
        call.respondSse {
            orchestrator.chatStream(
                userId = r.userId,
                spaceId = spaceId,
                message = r.message,
                requestHistory = r.history.map { it.role to it.content },
                persistHistory = true,
                useStoredHistory = true,
                emit = { ev, data -> send(ev, data) },
                isCancelled = { cancelled.get() },
            )
        }
    }
}
