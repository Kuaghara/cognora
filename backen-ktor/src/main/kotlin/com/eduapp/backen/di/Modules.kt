package com.eduapp.backen.di

import com.eduapp.backen.config.AppConfig
import com.eduapp.backen.data.database.DatabaseFactory
import com.eduapp.backen.data.repository.AssistantHistoryRepositoryImpl
import com.eduapp.backen.data.repository.PlanRepositoryImpl
import com.eduapp.backen.data.repository.ProblemRecordRepositoryImpl
import com.eduapp.backen.data.repository.RecommendationRepositoryImpl
import com.eduapp.backen.data.repository.ReciteArticleRepositoryImpl
import com.eduapp.backen.data.repository.ReciteRecordRepositoryImpl
import com.eduapp.backen.data.repository.SpaceRepositoryImpl
import com.eduapp.backen.data.repository.StudyReportRepositoryImpl
import com.eduapp.backen.data.repository.UserRepositoryImpl
import com.eduapp.backen.data.repository.WrongBookRepositoryImpl
import com.eduapp.backen.domain.usecase.ActivateSpaceUseCase
import com.eduapp.backen.domain.usecase.AddWrongBookUseCase
import com.eduapp.backen.domain.usecase.CreatePlanUseCase
import com.eduapp.backen.domain.usecase.CreateReciteArticleUseCase
import com.eduapp.backen.domain.usecase.CreateSpaceUseCase
import com.eduapp.backen.domain.usecase.DeletePlanUseCase
import com.eduapp.backen.domain.usecase.DeleteReciteArticleUseCase
import com.eduapp.backen.domain.usecase.DeleteSpaceUseCase
import com.eduapp.backen.domain.usecase.DeleteWrongBookUseCase
import com.eduapp.backen.domain.usecase.GetCurrentSpaceUseCase
import com.eduapp.backen.domain.usecase.GetReciteArticlesUseCase
import com.eduapp.backen.domain.usecase.GetSpacesUseCase
import com.eduapp.backen.domain.usecase.GetWeekPlansUseCase
import com.eduapp.backen.domain.usecase.GetWeeklyReportUseCase
import com.eduapp.backen.domain.usecase.GetWrongBookUseCase
import com.eduapp.backen.domain.usecase.LoginUseCase
import com.eduapp.backen.domain.usecase.PatchPlanUseCase
import com.eduapp.backen.domain.usecase.RegisterUseCase
import com.eduapp.backen.domain.usecase.SessionTokenService
import com.eduapp.backen.domain.usecase.UpdateProfileUseCase
import com.eduapp.backen.domain.usecase.UpdateReciteArticleUseCase
import com.eduapp.backen.domain.usecase.UpdateSpaceUseCase
import com.eduapp.backen.domain.usecase.UpdateWrongBookUseCase
import com.eduapp.backen.domain.usecase.ValidateSessionUseCase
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
    single { PlanRepositoryImpl(get()) }
    single { WrongBookRepositoryImpl(get()) }
    single { StudyReportRepositoryImpl() }
    single { ReciteArticleRepositoryImpl(get()) }
}

val useCaseModule = module {
    // Auth
    factory { RegisterUseCase(get(), get()) }; factory { LoginUseCase(get()) }; factory { UpdateProfileUseCase(get()) }
    single { SessionTokenService(get(), get()) }; factory { ValidateSessionUseCase(get()) }
    // Space
    factory { GetSpacesUseCase(get()) }; factory { GetCurrentSpaceUseCase(get()) }; factory { CreateSpaceUseCase(get()) }; factory { UpdateSpaceUseCase(get()) }; factory { ActivateSpaceUseCase(get()) }; factory { DeleteSpaceUseCase(get()) }
    // Plan
    factory { GetWeekPlansUseCase(get(), get()) }; factory { CreatePlanUseCase(get(), get()) }; factory { PatchPlanUseCase(get()) }; factory { DeletePlanUseCase(get()) }
    // WrongBook
    factory { GetWrongBookUseCase(get()) }; factory { AddWrongBookUseCase(get(), get()) }; factory { UpdateWrongBookUseCase(get()) }; factory { DeleteWrongBookUseCase(get()) }
    // Report
    factory { GetWeeklyReportUseCase(get(), get()) }
    // Recite
    factory { GetReciteArticlesUseCase(get()) }; factory { CreateReciteArticleUseCase(get(), get()) }; factory { UpdateReciteArticleUseCase(get()) }; factory { DeleteReciteArticleUseCase(get()) }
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
