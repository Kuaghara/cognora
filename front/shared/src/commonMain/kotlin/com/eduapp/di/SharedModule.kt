package com.eduapp.di

import com.eduapp.data.remote.AuthApi
import com.eduapp.data.remote.EduHttpClient
import com.eduapp.data.repository.AuthRepository
import com.eduapp.data.repository.AuthRepositoryImpl
import com.eduapp.presentation.feature.auth.AuthUseCase
import com.eduapp.presentation.feature.auth.AuthViewModel
import org.koin.core.module.Module
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module

private const val DefaultBackendBaseUrl = "http://10.0.2.2:8080"

val platformModule: Module = module { }

val sharedModule = module {
    single { EduHttpClient(getProperty("backendBaseUrl", DefaultBackendBaseUrl)) }
    single { AuthApi(get()) }

    single<AuthRepository> { AuthRepositoryImpl(get()) }

    factory { AuthUseCase(get()) }
    viewModel { AuthViewModel(get()) }
}

val appModules: List<Module> = listOf(platformModule, sharedModule)
