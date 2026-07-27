package com.eduapp.backen

import com.eduapp.backen.config.AppConfig
import com.eduapp.backen.data.database.DatabaseFactory
import com.eduapp.backen.di.aiModule
import com.eduapp.backen.di.appModule
import com.eduapp.backen.di.integrationModule
import com.eduapp.backen.di.repositoryModule
import com.eduapp.backen.di.useCaseModule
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

/**
 * Ktor 应用启动入口。委托给 [EngineMain.main] 启动 Netty 服务器。
 */
fun main(args: Array<String>) = EngineMain.main(args)

/**
 * 应用模块主配置函数。初始化数据库、Koin DI 容器、Ktor 插件和路由。
 *
 * ## 职责
 * - 从 HOCON 配置加载 AppConfig
 * - 初始化数据库连接池
 * - 安装 Koin（app / repository / useCase / integration / ai 模块）
 * - 安装 RequestId、SessionAuth、ExceptionHandler 插件
 * - 安装 ContentNegotiation 并配置 kotlinx.serialization JSON
 * - 注册所有业务路由
 */
fun Application.module() {
    val appConfig = AppConfig.from(environment.config)
    // 提前初始化数据库
    DatabaseFactory.init(appConfig.database)
    install(Koin) { modules(appModule(appConfig), repositoryModule, useCaseModule, integrationModule, aiModule) }
    install(RequestIdPlugin)
    install(SessionAuthPlugin)
    installExceptionHandlerPlugin()
    install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true; explicitNulls = false }) }
    routing { configureRoutes() }
}
