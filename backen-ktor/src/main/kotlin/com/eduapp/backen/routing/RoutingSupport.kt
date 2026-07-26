package com.eduapp.backen.routing

import io.ktor.server.application.ApplicationCall
import org.koin.ktor.ext.getKoin

/**
 * 在路由处理器内从 Koin 容器解析依赖，替代冗长的
 * `call.application.getKoin().get<T>()` 样板，统一写作 `call.di<T>()`。
 */
inline fun <reified T : Any> ApplicationCall.di(): T = application.getKoin().get()
