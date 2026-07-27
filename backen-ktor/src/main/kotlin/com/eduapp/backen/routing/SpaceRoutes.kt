package com.eduapp.backen.routing

import com.eduapp.backen.api.dto.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.usecase.*
import com.eduapp.backen.integration.ai.ChatCompletionPort
import io.ktor.server.request.receive
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

/**
 * 学习空间相关路由集合，挂载在 /api/spaces 路径。
 *
 * ## 路由概览
 * - `GET /` — 获取用户所有空间
 * - `GET /current` — 获取当前激活空间
 * - `GET /templates` — 获取预设模板列表
 * - `POST /` — 创建空间
 * - `PUT /{id}` — 更新空间
 * - `DELETE /{id}` — 软删除空间
 * - `POST /{id}/activate` — 激活空间
 * - `DELETE /{id}/countdown` — 移除倒计时
 * - `GET/PUT /{id}/assistant-persona` — 助学团人设读写
 * - `GET/PUT /{id}/workspace-config` — 工作区配置读写
 * - `GET/PUT /{id}/feature-data/{featureCode}` — 小功能数据读写
 * - `GET /{id}/curated-content` — 精选资料（支持跨空间回退）
 */
fun Route.spaceRoutes() = route("/api/spaces") {
    val clock = java.time.Clock.systemUTC()

    get {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetSpacesUseCase>()(uid).map { it.toResponse(clock) })
    }
    get("/current") {
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetCurrentSpaceUseCase>()(uid).toResponse(clock))
    }
    get("/templates") {
        call.respondOk(call.di<GetSpaceTemplatesUseCase>()())
    }
    post {
        val r = call.receive<SpaceCreateRequest>()
        call.respondOk(call.di<CreateSpaceUseCase>()(r.name ?: "", r.templateType ?: "CUSTOM", r.goal, r.examDate, r.userId, true).toResponse(clock))
    }
    put("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val r = call.receive<SpaceUpdateRequest>()
        call.respondOk(call.di<UpdateSpaceUseCase>()(id, r.userId, r.name ?: "", r.goal, r.examDate).toResponse(clock))
    }
    delete("/{id}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val deleted = call.di<DeleteSpaceUseCase>()(id, uid)
        call.respondOk(SpaceDeleteResponse(true, deleted.id))
    }
    post("/{id}/activate") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<ActivateSpaceUseCase>()(id, uid).toResponse(clock))
    }
    delete("/{id}/countdown") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<RemoveCountdownUseCase>()(id, uid).toResponse(clock))
    }
    // 助学团人设
    get("/{id}/assistant-persona") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val repo = call.di<com.eduapp.backen.domain.repository.AssistantPersonaRepository>()
        call.respondOk(withContext(Dispatchers.IO) { repo.getOrCreateDefault(uid, id).toResponse() })
    }
    put("/{id}/assistant-persona") {
        val r = call.receive<SpaceAssistantPersonaUpdateRequest>()
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val repo = call.di<com.eduapp.backen.domain.repository.AssistantPersonaRepository>()
        call.respondOk(withContext(Dispatchers.IO) { repo.upsert(id, r.userId, r.assistantName, r.assistantAvatarKey, r.assistantBio).toResponse() })
    }
    // 工作区配置
    get("/{id}/workspace-config") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        call.respondOk(call.di<GetWorkspaceConfigUseCase>()(id, uid))
    }
    put("/{id}/workspace-config") {
        val r = call.receive<SpaceWorkspaceConfigUpdateBody>()
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        call.di<UpdateWorkspaceConfigUseCase>()(id, r.userId, r.secondaryFeatures)
        // 更新后重新读取完整配置返回，确保响应格式与 GET 一致
        call.respondOk(call.di<GetWorkspaceConfigUseCase>()(id, r.userId))
    }
    // 小功能数据
    get("/{id}/feature-data/{featureCode}") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val code = call.parameters["featureCode"] ?: throw BadRequestException("featureCode")
        call.respondOk(call.di<GetFeatureDataUseCase>()(id, uid, code))
    }
    put("/{id}/feature-data/{featureCode}") {
        val r = call.receive<SpaceFeatureDataUpdateBody>()
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val code = call.parameters["featureCode"] ?: throw BadRequestException("featureCode")
        val repo = call.di<com.eduapp.backen.domain.repository.SpaceFeatureDataRepository>()
        val payload = r.payload?.toString().orEmpty()
        call.respondOk(withContext(Dispatchers.IO) { repo.upsert(r.userId, id, code.trim().lowercase(), payload).toResponse() })
    }
    // 精选资料（只读，含跨空间同 preset 回退）
    get("/{id}/curated-content") {
        val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id")
        val uid = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId")
        val repo = call.di<com.eduapp.backen.domain.repository.SpaceCuratedContentRepository>()
        val items = withContext(Dispatchers.IO) {
            val direct = repo.findEnabledBySpace(id)
            if (direct.isNotEmpty()) return@withContext direct
            // 跨空间回退：同用户同 preset 的其他空间的资料
            val spacesRepo = call.di<com.eduapp.backen.domain.repository.SpaceRepository>()
            val currentSpace = spacesRepo.findByIdAndUser(id, uid) ?: return@withContext emptyList<com.eduapp.backen.domain.model.SpaceCuratedContentRow>()
            val preset = com.eduapp.backen.domain.model.SpacePreset.resolve(currentSpace.presetType, currentSpace.name)
            if (preset == com.eduapp.backen.domain.model.SpacePreset.CUSTOM) return@withContext emptyList<com.eduapp.backen.domain.model.SpaceCuratedContentRow>()
            val allSpaces = spacesRepo.listByUser(uid)
            val fallbackSpace = allSpaces.firstOrNull { s ->
                com.eduapp.backen.domain.model.SpacePreset.resolve(s.presetType, s.name) == preset && repo.findEnabledBySpace(s.id).isNotEmpty()
            } ?: return@withContext emptyList<com.eduapp.backen.domain.model.SpaceCuratedContentRow>()
            repo.findEnabledBySpace(fallbackSpace.id)
        }
        call.respondOk(items.map { it.toResponse() })
    }
}

/** 助学团人设更新请求体。 */
@Serializable private data class SpaceAssistantPersonaUpdateRequest(val userId: Long, val assistantName: String, val assistantAvatarKey: String, val assistantBio: String)

/** 工作区副功能配置更新请求体。 */
@Serializable private data class SpaceWorkspaceConfigUpdateBody(val userId: Long, val secondaryFeatures: List<String> = emptyList())

/** 小功能数据更新请求体，payload 为任意 JSON。 */
@Serializable private data class SpaceFeatureDataUpdateBody(val userId: Long, val payload: JsonElement? = null)
