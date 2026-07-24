package com.eduapp.backen.routing
import io.ktor.server.response.respondText
import io.ktor.server.routing.*
fun Route.planRoutes() = route("/api/plans") { get { call.respondText("plans") } }
