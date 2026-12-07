package org.example.front.di

import org.example.front.core.auth.AuthenticatedApiClient
import org.example.front.core.auth.BackendAuthService
import org.example.front.core.auth.PersistentDeviceIdProvider
import org.example.front.core.auth.PersistentSecureTokenStorage
import org.example.front.core.edge.EdgeModelManager
import org.example.front.core.edge.EdgeTextFallback
import org.example.front.core.edge.ManagedEdgeTextFallback
import org.example.front.core.edge.ManagedPhotoEdgeModelSolver
import org.example.front.network.EduApiClient
import org.example.front.pages.assistant.AssistantRepository
import org.example.front.pages.assistant.AssistantViewModel
import org.example.front.pages.assistant.NetworkAssistantRepository
import org.example.front.pages.auth.AuthViewModel
import org.example.front.pages.main.MainPageViewModel
import org.example.front.pages.photo.DefaultPhotoJudgeFallback
import org.example.front.pages.photo.DefaultPhotoJudgePlatform
import org.example.front.pages.photo.DefaultPhotoJudgeUseCase
import org.example.front.pages.photo.EduApiPhotoJudgeRepository
import org.example.front.pages.photo.PhotoEdgeModelSolver
import org.example.front.pages.photo.PhotoJudgeFallback
import org.example.front.pages.photo.PhotoJudgePlatform
import org.example.front.pages.photo.PhotoJudgeRepository
import org.example.front.pages.photo.PhotoJudgeUseCase
import org.example.front.pages.photo.PhotoJudgeViewModel
import org.example.front.pages.plan.DefaultLearningSpaceMutationUseCase
import org.example.front.pages.plan.DefaultLearningSpaceRepository
import org.example.front.pages.plan.DefaultPlanUseCase
import org.example.front.pages.plan.LearningSpaceAiSettingsViewModel
import org.example.front.pages.plan.LearningSpaceMutationUseCase
import org.example.front.pages.plan.LearningSpaceRefreshEvents
import org.example.front.pages.plan.LearningSpaceRepository
import org.example.front.pages.plan.LearningSpaceUseCases
import org.example.front.pages.plan.LearningSpaceViewModel
import org.example.front.pages.plan.NetworkPlanRepository
import org.example.front.pages.plan.PlanRepository
import org.example.front.pages.plan.PlanUseCase
import org.example.front.pages.plan.PlanViewModel
import org.example.front.pages.profile.DefaultProfileRepository
import org.example.front.pages.profile.DefaultProfileUseCase
import org.example.front.pages.profile.ProfileRepository
import org.example.front.pages.profile.ProfileUseCase
import org.example.front.pages.profile.ProfileViewModel
import org.example.front.pages.report.NetworkWeeklyReportRepository
import org.example.front.pages.report.WeeklyReportRepository
import org.example.front.pages.report.WeeklyReportUseCase
import org.example.front.pages.report.WeeklyReportViewModel
import org.example.front.pages.recite.DefaultReciteRepository
import org.example.front.pages.recite.PlatformReciteVoiceEngine
import org.example.front.pages.recite.ReciteRepository
import org.example.front.pages.recite.ReciteViewModel
import org.example.front.pages.recite.ReciteVoiceEngine
import org.example.front.pages.root.AppRootSessionGateway
import org.example.front.pages.root.AppRootViewModel
import org.example.front.pages.root.DefaultAppRootSessionGateway
import org.example.front.pages.space.NetworkSpaceRepository
import org.example.front.pages.space.SpaceRepository
import org.example.front.pages.space.SpaceUseCases
import org.example.front.pages.space.SpaceViewModel
import org.example.front.pages.wrongbook.DefaultWrongBookUseCase
import org.example.front.pages.wrongbook.EduApiWrongBookRepository
import org.example.front.pages.wrongbook.WrongBookRepository
import org.example.front.pages.wrongbook.WrongBookUseCase
import org.example.front.pages.wrongbook.WrongBookViewModel
import org.koin.dsl.module
import org.koin.core.module.dsl.viewModel

val appModule = module {
    single { PersistentSecureTokenStorage() }
    single { PersistentDeviceIdProvider() }
    single {
        AuthenticatedApiClient.create(
            storage = get<PersistentSecureTokenStorage>(),
            deviceIdProvider = get<PersistentDeviceIdProvider>()
        )
    }
    single {
        BackendAuthService(
            client = get<AuthenticatedApiClient>(),
            tokenStorage = get<PersistentSecureTokenStorage>(),
            deviceIdProvider = get<PersistentDeviceIdProvider>()
        )
    }
    single { EduApiClient(get<AuthenticatedApiClient>()) }
    viewModel { AuthViewModel(get()) }
    viewModel { MainPageViewModel(get<EduApiClient>()) }

    single<SpaceRepository> { NetworkSpaceRepository(get()) }
    single { SpaceUseCases(get()) }
    viewModel { SpaceViewModel(get()) }

    single<AppRootSessionGateway> {
        DefaultAppRootSessionGateway(
            tokenStorage = get(),
            authService = get(),
            apiClient = get()
        )
    }
    viewModel { AppRootViewModel(get()) }

    single { EdgeModelManager() }
    single<EdgeTextFallback> { ManagedEdgeTextFallback(get()) }
    single<PhotoEdgeModelSolver> { ManagedPhotoEdgeModelSolver(get()) }
    single<PhotoJudgeFallback> { DefaultPhotoJudgeFallback(get()) }
    single<PhotoJudgePlatform> { DefaultPhotoJudgePlatform() }
    single<PhotoJudgeRepository> { EduApiPhotoJudgeRepository(get()) }
    single<PhotoJudgeUseCase> { DefaultPhotoJudgeUseCase(get(), get(), get()) }
    viewModel { parameters ->
        PhotoJudgeViewModel(
            userId = parameters.get(),
            useCase = get(),
            allowEdgeModelFallback = parameters.get()
        )
    }

    single<ReciteRepository> { DefaultReciteRepository(get()) }
    factory<ReciteVoiceEngine> { PlatformReciteVoiceEngine() }
    viewModel { parameters ->
        ReciteViewModel(
            userId = parameters.get(),
            repository = get(),
            voiceEngine = get()
        )
    }

    single<WrongBookRepository> { EduApiWrongBookRepository(get()) }
    single<WrongBookUseCase> { DefaultWrongBookUseCase(get()) }
    viewModel { parameters ->
        WrongBookViewModel(
            initialUserId = parameters.get(),
            useCase = get(),
            edgeFallback = get()
        )
    }

    single<ProfileRepository> { DefaultProfileRepository(get()) }
    single<ProfileUseCase> { DefaultProfileUseCase(get()) }
    viewModel { ProfileViewModel(get()) }

    single<WeeklyReportRepository> { NetworkWeeklyReportRepository(get()) }
    single { WeeklyReportUseCase(get()) }
    viewModel { parameters ->
        WeeklyReportViewModel(
            userId = parameters.get(),
            useCase = get(),
            edgeFallback = get()
        )
    }

    single<PlanRepository> { NetworkPlanRepository(get()) }
    single<PlanUseCase> { DefaultPlanUseCase(get()) }
    viewModel { parameters ->
        PlanViewModel(
            initialUserId = parameters.get(),
            useCase = get()
        )
    }

    single { LearningSpaceRefreshEvents() }
    single<LearningSpaceMutationUseCase> { DefaultLearningSpaceMutationUseCase(get(), get()) }
    single<LearningSpaceRepository> { DefaultLearningSpaceRepository(get()) }
    single { LearningSpaceUseCases(get(), get()) }
    viewModel { parameters ->
        LearningSpaceViewModel(
            userId = parameters.get(),
            useCases = get(),
            edgeFallback = get()
        )
    }
    viewModel { LearningSpaceAiSettingsViewModel() }

    single<AssistantRepository> {
        NetworkAssistantRepository(get<EduApiClient>())
    }
    viewModel { parameters ->
        AssistantViewModel(
            userId = parameters.get(),
            repository = get(),
            edgeFallback = get()
        )
    }
}
