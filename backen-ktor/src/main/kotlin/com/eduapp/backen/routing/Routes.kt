package com.eduapp.backen.routing

import io.ktor.server.routing.Route

fun Route.configureRoutes() {
    authRoutes()
    spaceRoutes()
    analyzeRoutes()
    assistantRoutes()
    planRoutes()
    wrongBookRoutes()
    reciteRoutes()
    reportRoutes()
    recommendationRoutes()
}
