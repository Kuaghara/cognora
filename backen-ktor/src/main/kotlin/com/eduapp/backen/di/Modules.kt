package com.eduapp.backen.di

import com.eduapp.backen.config.AppConfig
import com.eduapp.backen.data.database.DatabaseFactory
import com.eduapp.backen.data.repository.AssistantHistoryRepositoryImpl
import com.eduapp.backen.data.repository.ProblemRecordRepositoryImpl
import com.eduapp.backen.data.repository.RecommendationRepositoryImpl
import com.eduapp.backen.data.repository.ReciteRecordRepositoryImpl
import com.eduapp.backen.data.repository.SpaceRepositoryImpl
import com.eduapp.backen.data.repository.UserRepositoryImpl
import com.eduapp.backen.domain.usecase.AnalyzePhotoUseCase
import com.eduapp.backen.domain.usecase.AnalyzeReciteUseCase
import com.eduapp.backen.domain.usecase.ChatUseCase
import com.eduapp.backen.domain.usecase.CreateSpaceUseCase
import com.eduapp.backen.domain.usecase.LoginUseCase
import com.eduapp.backen.domain.usecase.PlanUseCase
import com.eduapp.backen.domain.usecase.RegisterUseCase
import com.eduapp.backen.domain.usecase.SessionTokenService
import com.eduapp.backen.domain.usecase.UpdateProfileUseCase
import com.eduapp.backen.domain.usecase.ValidateSessionUseCase
import com.eduapp.backen.domain.usecase.WrongBookUseCase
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
    single { Clock.systemUTC() }
    // Database is initialized eagerly in Application.module()
    single<Database> { DatabaseFactory.getInstance() }
}

val repositoryModule = module {
    single { UserRepositoryImpl(get()) }
    single { SpaceRepositoryImpl(get()) }
    single { AssistantHistoryRepositoryImpl(get()) }
    single { ProblemRecordRepositoryImpl(get()) }
    single { ReciteRecordRepositoryImpl(get()) }
    single { RecommendationRepositoryImpl(get()) }
}

val useCaseModule = module {
    factory { RegisterUseCase(get(), get()) }; factory { LoginUseCase(get()) }; factory { UpdateProfileUseCase(get()) }
    factory { AnalyzePhotoUseCase() }; factory { AnalyzeReciteUseCase() }; factory { CreateSpaceUseCase() }; factory { ChatUseCase() }; factory { PlanUseCase() }; factory { WrongBookUseCase() }
    single { SessionTokenService(get(), get()) }; factory { ValidateSessionUseCase(get()) }
}

val integrationModule = module {
    single { DeepSeekChatAdapter() }
    single<ChatCompletionPort> { get<DeepSeekChatAdapter>() }
    single<JsonCompletionPort> { get<DeepSeekChatAdapter>() }
    single<StreamingCompletionPort> { get<DeepSeekChatAdapter>() }
    single<PhotoJudgePort> { KoogPhotoJudgeAdapter() }
    single<ReciteAdvicePort> { KoogReciteAdviceAdapter() }
}

val routingModule = module { }
