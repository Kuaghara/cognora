package com.eduapp.backen.routing

import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.route

fun Route.configureRoutes() {
    authRoutes()
    spaceRoutes()
    analyzeRoutes()
    assistantRoutes()
    planRoutes()
    wrongBookRoutes()
    reciteRoutes()
    reportRoutes()
}

fun Route.spaceRoutes() = route("/api/spaces") { }
fun Route.analyzeRoutes() = route("/api/analyze") { }
fun Route.assistantRoutes() = route("/api/assistant") { }
fun Route.planRoutes() = route("/api/plans") { }
fun Route.wrongBookRoutes() = route("/api/wrongbook") { }
fun Route.reciteRoutes() = route("/api/recite") { }
fun Route.reportRoutes() = route("/api/reports") { }
