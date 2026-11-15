package com.eduapp.backen.di

import com.eduapp.backen.config.AppConfig
import com.eduapp.backen.data.database.DatabaseFactory
import com.eduapp.backen.data.repository.*
import com.eduapp.backen.domain.repository.*
import com.eduapp.backen.domain.service.PhotoRuleEngine
import com.eduapp.backen.domain.service.ReciteComparisonEngine
import com.eduapp.backen.domain.usecase.*
import com.eduapp.backen.integration.ai.ChatCompletionPort
import com.eduapp.backen.integration.ai.JsonCompletionPort
import com.eduapp.backen.integration.ai.PhotoJudgeGateway
import com.eduapp.backen.integration.ai.ReciteAdviceGateway
import com.eduapp.backen.integration.ai.StreamingCompletionPort
import com.eduapp.backen.integration.ai.assistant.AssistantOrchestrator
import com.eduapp.backen.integration.ai.assistant.AssistantToolExecutor
import com.eduapp.backen.integration.ai.deepseek.DeepSeekChatAdapter
import com.eduapp.backen.integration.ai.deepseek.DeepSeekPhotoJudgeGateway
import com.eduapp.backen.integration.ai.deepseek.DeepSeekReciteAdviceGateway
import org.jetbrains.exposed.v1.jdbc.Database
import org.koin.core.module.Module
import org.koin.dsl.module
import java.time.Clock

/** 顶层 Koin 模块：组装应用配置与数据库单例。 */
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
    single<ProblemRecordRepository> { ProblemRecordRepositoryImpl(get()) }
    single<ReciteRecordRepository> { ReciteRecordRepositoryImpl(get()) }
    single<KnowledgeTagRepository> { KnowledgeTagRepositoryImpl(get()) }
    single<AssistantHistoryRepository> { AssistantHistoryRepositoryImpl(get()) }
    single<AssistantPersonaRepository> { AssistantPersonaRepositoryImpl(get()) }
    single<RecommendationRepository> { RecommendationRepositoryImpl(get()) }
    single<SpaceWorkspaceConfigRepository> { SpaceWorkspaceConfigRepositoryImpl(get()) }
    single<SpaceFeatureDataRepository> { SpaceFeatureDataRepositoryImpl(get()) }
    single<SpaceCuratedContentRepository> { SpaceCuratedContentRepositoryImpl() }
}

/**
 * 用例层模块：将所有业务用例注册为 Koin factory。
 *
 * ## 职责
 * - 注册 Auth / Space / Plan / WrongBook / Report / Recite / Recommendation 等用例
 * - 每个用例均为 factory 作用域（每次注入新实例）
 */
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
    factory { GetWeeklyReportUseCase(get(), get(), get()) }
    // P2: Space sub-features
    factory { GetSpaceTemplatesUseCase() }
    factory { GetWorkspaceConfigUseCase(get(), get(), get()) }
    factory { UpdateWorkspaceConfigUseCase(get()) }
    factory { RemoveCountdownUseCase(get()) }
    factory { GetFeatureDataUseCase(get()) }
    // P2: Recommendation & KnowledgeTag
    factory { GetRecommendationsUseCase(get(), get()) }
    factory { GenerateRecommendationsUseCase(get(), get(), get(), get(), get()) } // JsonCompletionPort 替代 PhotoJudgeGateway
    factory { DeleteRecommendationUseCase(get(), get()) }
    factory { ListKnowledgeTagsUseCase(get()) }
    // Recite
    factory { GetReciteArticlesUseCase(get()) }
    factory { CreateReciteArticleUseCase(get(), get()) }
    factory { UpdateReciteArticleUseCase(get()) }
    factory { DeleteReciteArticleUseCase(get()) }
}

/**
 * 集成层模块：注册 DeepSeek AI 适配器及各端口绑定。
 *
 * ## 职责
 * - 创建 DeepSeekChatAdapter 单例
 * - 将同一适配器绑定到 ChatCompletionPort / JsonCompletionPort / StreamingCompletionPort
 * - 注册拍照判题网关与背诵建议网关
 */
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
    single<PhotoJudgeGateway> { DeepSeekPhotoJudgeGateway(get(), get(), get()) }
    single<ReciteAdviceGateway> { DeepSeekReciteAdviceGateway(get(), get(), get()) }
    single { get<PhotoJudgeGateway>() as DeepSeekPhotoJudgeGateway }
    single { get<ReciteAdviceGateway>() as DeepSeekReciteAdviceGateway }
}

/** AI 应用服务：拍照判题级联、背诵检查、助学团编排。 */
val aiModule = module {
    single { PhotoRuleEngine() }
    single { ReciteComparisonEngine() }
    single { AnalyzeService(get(), get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    single { AssistantToolExecutor(get(), get(), get(), get(), get(), get()) }
    single { AssistantOrchestrator(get(), get(), get(), get(), get(), get()) }
}
