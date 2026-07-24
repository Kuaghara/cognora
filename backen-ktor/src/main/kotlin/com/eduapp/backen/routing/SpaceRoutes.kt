package com.eduapp.backen.routing

import com.eduapp.backen.data.model.*
import com.eduapp.backen.domain.exception.BadRequestException
import com.eduapp.backen.domain.exception.UnauthorizedException
import com.eduapp.backen.domain.usecase.*
import com.eduapp.backen.plugin.AuthenticatedUserIdKey
import org.koin.ktor.ext.getKoin
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.spaceRoutes() {
    route("/api/spaces") {
        get {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetSpacesUseCase>().invoke(userId))
        }
        get("/current") {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetCurrentSpaceUseCase>().invoke(userId))
        }
        get("/templates") {
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetSpaceTemplatesUseCase>().invoke(userId))
        }
        post {
            call.respond(call.application.getKoin().get<CreateSpaceUseCase>().invoke(call.receive<SpaceCreateRequest>()))
        }
        put("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<UpdateSpaceUseCase>().invoke(id, call.receive<SpaceUpdateRequest>()))
        }
        delete("/{id}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<DeleteSpaceUseCase>().invoke(id, userId))
        }
        post("/{id}/activate") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<ActivateSpaceUseCase>().invoke(id, call.receive<SpaceActivateRequest>()))
        }
        get("/{id}/assistant-persona") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetSpaceAssistantPersonaUseCase>().invoke(id, userId))
        }
        put("/{id}/assistant-persona") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<UpdateSpaceAssistantPersonaUseCase>().invoke(id, call.receive<SpaceAssistantPersonaUpdateRequest>()))
        }
        get("/{id}/workspace-config") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetSpaceWorkspaceConfigUseCase>().invoke(id, userId))
        }
        put("/{id}/workspace-config") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            call.respond(call.application.getKoin().get<UpdateSpaceWorkspaceConfigUseCase>().invoke(id, call.receive<SpaceWorkspaceConfigUpdateRequest>()))
        }
        get("/{id}/feature-data/{code}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val code = call.parameters["code"] ?: throw BadRequestException("code required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetSpaceFeatureDataUseCase>().invoke(id, userId, code))
        }
        put("/{id}/feature-data/{code}") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val code = call.parameters["code"] ?: throw BadRequestException("code required")
            call.respond(call.application.getKoin().get<UpdateSpaceFeatureDataUseCase>().invoke(id, code, call.receive<SpaceFeatureDataUpdateRequest>()))
        }
        get("/{id}/curated-content") {
            val id = call.parameters["id"]?.toLongOrNull() ?: throw BadRequestException("id required")
            val userId = call.request.queryParameters["userId"]?.toLongOrNull() ?: throw BadRequestException("userId required")
            call.respond(call.application.getKoin().get<GetSpaceCuratedContentUseCase>().invoke(id, userId))
        }
    }
}
