package com.eduapp.backen.config

import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor
import java.util.concurrent.Executor

@Configuration
class SseAsyncConfig {
    // 给流式接口单独分配线程池，避免长连接任务挤占公共线程池。
    @Bean("sseTaskExecutor")
    fun sseTaskExecutor(): Executor {
        val executor = ThreadPoolTaskExecutor()
        executor.corePoolSize = 4
        executor.maxPoolSize = 16
        executor.queueCapacity = 200
        executor.setKeepAliveSeconds(60)
        executor.setThreadNamePrefix("sse-task-")
        executor.setWaitForTasksToCompleteOnShutdown(false)
        executor.initialize()
        return executor
    }
}
