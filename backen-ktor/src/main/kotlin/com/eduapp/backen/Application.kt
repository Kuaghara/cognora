package com.eduapp.backen

import com.eduapp.backen.config.AppConfig
import com.eduapp.backen.data.database.DatabaseFactory
import com.eduapp.backen.di.appModule
import com.eduapp.backen.di.integrationModule
import com.eduapp.backen.di.repositoryModule
import com.eduapp.backen.di.routingModule
import com.eduapp.backen.di.useCaseModule
import com.eduapp.backen.plugin.ApiResponsePlugin
import com.eduapp.backen.plugin.RequestIdPlugin
import com.eduapp.backen.plugin.SessionAuthPlugin
import com.eduapp.backen.plugin.installExceptionHandlerPlugin
import com.eduapp.backen.routing.configureRoutes
import io.ktor.serialization.kotlinx.json.json
import io.ktor.server.application.Application
import io.ktor.server.application.install
import io.ktor.server.netty.EngineMain
import io.ktor.server.plugins.contentnegotiation.ContentNegotiation
import io.ktor.server.routing.routing
import kotlinx.serialization.json.Json
import org.koin.ktor.plugin.Koin

fun main(args: Array<String>) = EngineMain.main(args)

fun Application.module() {
    val appConfig = AppConfig.from(environment.config)
    // Eagerly initialize database
    DatabaseFactory.init(appConfig.database)
    install(Koin) { modules(appModule(appConfig), repositoryModule, useCaseModule, integrationModule, routingModule) }
    install(RequestIdPlugin)
    install(SessionAuthPlugin)
    install(ApiResponsePlugin)
    installExceptionHandlerPlugin()
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    routing { configureRoutes() }
}
