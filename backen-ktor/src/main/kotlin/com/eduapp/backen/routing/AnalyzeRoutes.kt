package com.eduapp.backen.routing
import com.eduapp.backen.api.dto.ApiResponse
import io.ktor.server.response.respond
import io.ktor.server.routing.*

fun Route.analyzeRoutes() = route("/api/analyze") { get { call.respond(ApiResponse(0, "OK", "analyze", "N/A", "")) } }
