package org.example.front.di

import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import org.example.front.core.auth.AuthSession
import org.example.front.core.auth.AuthenticatedApiClient
import org.example.front.core.auth.DeviceIdProvider
import org.example.front.core.auth.SecureTokenStorage
import org.example.front.pages.photo.PhotoJudgeUseCase
import org.example.front.pages.photo.PhotoJudgeViewModel
import org.example.front.pages.plan.LearningSpaceAiSettingsViewModel
import org.example.front.pages.plan.LearningSpaceAiWorkbenchUseCase
import org.example.front.pages.plan.LearningSpaceAiWorkbenchViewModel
import org.example.front.pages.plan.LearningSpaceMutationUseCase
import org.example.front.pages.plan.LearningSpaceRefreshEvents
import org.example.front.pages.plan.LearningSpaceRepository
import org.example.front.pages.plan.LearningSpaceUseCases
import org.example.front.pages.plan.LearningSpaceViewModel
import org.example.front.pages.plan.PlanUseCase
import org.example.front.pages.plan.PlanViewModel
import org.example.front.pages.profile.ProfileUseCase
import org.example.front.pages.recite.ReciteRepository
import org.example.front.pages.recite.ReciteViewModel
import org.example.front.pages.wrongbook.WrongBookUseCase
import org.example.front.pages.wrongbook.WrongBookViewModel
import org.koin.core.Koin
import org.koin.core.parameter.parametersOf
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class AppModuleTest {

    @Test
    fun `page repositories and use cases are assembled by app module`() {
        withTestKoin { koin ->
            assertNotNull(koin.get<PhotoJudgeUseCase>())
            assertNotNull(koin.get<ReciteRepository>())
            assertNotNull(koin.get<WrongBookUseCase>())
            assertNotNull(koin.get<ProfileUseCase>())
            assertNotNull(koin.get<PlanUseCase>())
            assertNotNull(koin.get<LearningSpaceUseCases>())
        }
    }

    @Test
    fun `user scoped view models resolve with parameters`() {
        withTestKoin { koin ->
            val userId = 73L

            assertNotNull(koin.get<PhotoJudgeViewModel> { parametersOf(userId, false) })
            assertNotNull(koin.get<ReciteViewModel> { parametersOf(userId) })
            assertEquals(
                userId,
                koin.get<WrongBookViewModel> { parametersOf(userId) }.state.value.userId
            )
            assertEquals(
                userId,
                koin.get<PlanViewModel> { parametersOf(userId) }.state.value.userId
            )
            assertEquals(
                userId,
                koin.get<LearningSpaceViewModel> { parametersOf(userId) }.state.value.userId
            )
            assertEquals(
                userId,
                koin.get<LearningSpaceAiWorkbenchViewModel> { parametersOf(userId) }
                    .state.value.userId
            )
        }
    }

    @Test
    fun `learning space collaboration services resolve without route callbacks`() {
        withTestKoin { koin ->
            assertNotNull(koin.get<LearningSpaceRepository>())
            assertNotNull(koin.get<LearningSpaceMutationUseCase>())
            assertNotNull(koin.get<LearningSpaceRefreshEvents>())
            assertNotNull(koin.get<LearningSpaceAiWorkbenchUseCase>())
            assertNotNull(koin.get<LearningSpaceAiSettingsViewModel>())
        }
    }

    private fun withTestKoin(block: (Koin) -> Unit) {
        val apiClient = AuthenticatedApiClient.create(
            storage = InMemoryTokenStorage(),
            deviceIdProvider = FixedDeviceIdProvider,
            engine = MockEngine {
                respond(
                    content = "{}",
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, "application/json")
                )
            }
        )
        val application = koinApplication {
            modules(
                appModule,
                module {
                    single<AuthenticatedApiClient> { apiClient }
                }
            )
        }
        try {
            block(application.koin)
        } finally {
            application.close()
            apiClient.close()
        }
    }
}

private class InMemoryTokenStorage : SecureTokenStorage {
    private var session: AuthSession? = null

    override suspend fun readSession(): AuthSession? = session

    override suspend fun saveSession(session: AuthSession) {
        this.session = session
    }

    override suspend fun clearSession() {
        session = null
    }
}

private object FixedDeviceIdProvider : DeviceIdProvider {
    override suspend fun getOrCreateDeviceId(): String = "test-device"
}
