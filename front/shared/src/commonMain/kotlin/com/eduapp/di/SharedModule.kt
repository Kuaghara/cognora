package com.eduapp.di

import com.eduapp.data.remote.*
import com.eduapp.presentation.feature.assistant.AssistantUseCase
import com.eduapp.presentation.feature.assistant.AssistantViewModel
import com.eduapp.presentation.feature.auth.AuthUseCase
import com.eduapp.presentation.feature.auth.AuthViewModel
import com.eduapp.presentation.feature.main.MainUseCase
import com.eduapp.presentation.feature.main.MainViewModel
import com.eduapp.presentation.feature.photo.PhotoUseCase
import com.eduapp.presentation.feature.photo.PhotoViewModel
import com.eduapp.presentation.feature.plan.PlanUseCase
import com.eduapp.presentation.feature.plan.PlanViewModel
import com.eduapp.presentation.feature.profile.ProfileUseCase
import com.eduapp.presentation.feature.profile.ProfileViewModel
import com.eduapp.presentation.feature.recite.ReciteUseCase
import com.eduapp.presentation.feature.recite.ReciteViewModel
import com.eduapp.presentation.feature.space.SpaceUseCase
import com.eduapp.presentation.feature.space.SpaceViewModel
import com.eduapp.presentation.feature.wrongbook.WrongBookUseCase
import com.eduapp.presentation.feature.wrongbook.WrongBookViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

private const val DefaultBackendBaseUrl = "http://192.168.31.233:8080"

val platformModule: Module = module { }

val sharedModule = module {
    // HTTP Client
    single { EduHttpClient(getProperty("backendBaseUrl", DefaultBackendBaseUrl)) }

    // API Clients
    single { AuthApi(get()) }
    single { SpaceApi(get()) }
    single { AnalyzeApi(get()) }
    single { AssistantApi(get()) }
    single { ReciteArticleApi(get()) }
    single { WrongBookApi(get()) }
    single { PlanApi(get()) }
    single { ReportApi(get()) }
    single { KnowledgeTagApi(get()) }
    single { RecommendationApi(get()) }

    // UseCases
    factory { AuthUseCase(get()) }
    factory { ProfileUseCase(get()) }
    factory { MainUseCase(get(), get(), get(), get()) }
    factory { SpaceUseCase(get()) }
    factory { PlanUseCase(get()) }
    factory { WrongBookUseCase(get()) }
    factory { PhotoUseCase(get()) }
    factory { ReciteUseCase(get(), get()) }
    factory { AssistantUseCase(get()) }

    // ViewModels
    viewModel { AuthViewModel(get()) }
    viewModel { params -> ProfileViewModel(get(), params.getOrNull()) }
    viewModel { MainViewModel(get()) }
    viewModel { SpaceViewModel(get()) }
    viewModel { PlanViewModel(get()) }
    viewModel { WrongBookViewModel(get()) }
    viewModel { PhotoViewModel(get()) }
    viewModel { ReciteViewModel(get()) }
    viewModel { AssistantViewModel(get()) }
}

val appModules: List<Module> = listOf(platformModule, sharedModule)
