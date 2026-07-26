package com.eduapp.backen.routing
import com.eduapp.backen.api.dto.ApiResponse
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.assistantRoutes() = route("/api/assistant") { get { call.respond(ApiResponse(0, "OK", "assistant", "N/A", "")) } }
