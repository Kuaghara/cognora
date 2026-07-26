package com.eduapp.backen.di

import com.eduapp.backen.config.AppConfig
import com.eduapp.backen.data.database.DatabaseFactory
import com.eduapp.backen.data.repository.*
import com.eduapp.backen.domain.repository.*
import com.eduapp.backen.domain.usecase.*
import com.eduapp.backen.integration.ai.ChatCompletionPort
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.PhotoJudgePort
import com.eduapp.backen.integration.ai.ReciteAdvicePort
import com.eduapp.backen.integration.ai.StreamingCompletionPort
import com.eduapp.backen.integration.ai.deepseek.DeepSeekChatAdapter
import com.eduapp.backen.integration.ai.koog.KoogPhotoJudgeAdapter
import com.eduapp.backen.integration.ai.koog.KoogReciteAdviceAdapter
import org.jetbrains.exposed.sql.Database
import org.koin.core.module.Module
import org.koin.dsl.module
import java.time.Clock

fun appModule(config: AppConfig): Module = module {
    single { config }
    single { config.session }
    single { config.deepSeek }
    single { Clock.systemUTC() }
    // 数据库在 Application.module() 中已提前初始化
    single<Database> { DatabaseFactory.getInstance() }
}

/** 仓储：绑定「接口 → 实现」，用例只依赖接口，完成依赖反转。 */
val repositoryModule = module {
    single<UserRepository> { UserRepositoryImpl(get()) }
    single<SpaceRepository> { SpaceRepositoryImpl(get()) }
    single<PlanRepository> { PlanRepositoryImpl(get()) }
    single<WrongBookRepository> { WrongBookRepositoryImpl(get()) }
    single<ReciteArticleRepository> { ReciteArticleRepositoryImpl(get()) }
    single<StudyReportRepository> { StudyReportRepositoryImpl() }
    // 以下仓储暂无用例消费，为 P2/P3（拍照判题/背诵检查/推荐/助学团历史）预留
    single { ProblemRecordRepositoryImpl(get()) }
    single { ReciteRecordRepositoryImpl(get()) }
    single { RecommendationRepositoryImpl(get()) }
    single { AssistantHistoryRepositoryImpl(get()) }
}

val useCaseModule = module {
    // Auth
    factory { RegisterUseCase(get(), get()) }
    factory { LoginUseCase(get()) }
    factory { UpdateProfileUseCase(get()) }
    single { SessionTokenService(get(), get()) }
    factory { ValidateSessionUseCase(get()) }
    // Space
    factory { GetSpacesUseCase(get()) }
    factory { GetCurrentSpaceUseCase(get()) }
    factory { CreateSpaceUseCase(get()) }
    factory { UpdateSpaceUseCase(get()) }
    factory { ActivateSpaceUseCase(get()) }
    factory { DeleteSpaceUseCase(get()) }
    // Plan
    factory { GetWeekPlansUseCase(get()) }
    factory { CreatePlanUseCase(get(), get()) }
    factory { PatchPlanUseCase(get()) }
    factory { DeletePlanUseCase(get()) }
    // WrongBook
    factory { GetWrongBookUseCase(get()) }
    factory { AddWrongBookUseCase(get(), get()) }
    factory { UpdateWrongBookUseCase(get()) }
    factory { DeleteWrongBookUseCase(get()) }
    // Report
    factory { GetWeeklyReportUseCase(get()) }
    // Recite
    factory { GetReciteArticlesUseCase(get()) }
    factory { CreateReciteArticleUseCase(get(), get()) }
    factory { UpdateReciteArticleUseCase(get()) }
    factory { DeleteReciteArticleUseCase(get()) }
}

val integrationModule = module {
    single {
        val cfg = get<com.eduapp.backen.config.DeepSeekConfig>()
        DeepSeekChatAdapter(
            baseUrl = cfg.baseUrl,
            apiKey = cfg.apiKey,
            model = cfg.judgeModel,
            maxRetries = cfg.maxRetries,
            backoffMillis = cfg.retryBackoffMillis,
            connectTimeout = cfg.connectTimeoutMillis,
            readTimeout = cfg.readTimeoutMillis,
            requestTimeout = cfg.requestTimeoutMillis,
            streamIdleTimeout = cfg.streamIdleTimeoutMillis,
        )
    }
    single<ChatCompletionPort> { get<DeepSeekChatAdapter>() }
    single<JsonCompletionPort> { get<DeepSeekChatAdapter>() }
    single<StreamingCompletionPort> { get<DeepSeekChatAdapter>() }
    single<PhotoJudgePort> { KoogPhotoJudgeAdapter() }
    single<ReciteAdvicePort> { KoogReciteAdviceAdapter() }
}
