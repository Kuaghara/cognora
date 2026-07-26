package com.eduapp.backen.domain.usecase

import com.eduapp.backen.config.SessionConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class ValidateSessionUseCaseTest {

    private val baseInstant = Instant.parse("2026-06-01T00:00:00Z")
    private val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
    private val config = SessionConfig(enabled = true, headerName = "X-Session-Token", ttlSeconds = 3600)

    @Test
    fun `valid token returns userId`() {
        val sessionService = SessionTokenService(config, clock)
        val useCase = ValidateSessionUseCase(sessionService)

        val token = sessionService.issueToken(42L)
        val result = useCase(token)

        assertEquals(42L, result)
    }

    @Test
    fun `null token returns null`() {
        val sessionService = SessionTokenService(config, clock)
        val useCase = ValidateSessionUseCase(sessionService)

        assertNull(useCase(null))
    }

    @Test
    fun `empty token returns null`() {
        val sessionService = SessionTokenService(config, clock)
        val useCase = ValidateSessionUseCase(sessionService)

        assertNull(useCase(""))
    }

    @Test
    fun `blank token returns null`() {
        val sessionService = SessionTokenService(config, clock)
        val useCase = ValidateSessionUseCase(sessionService)

        assertNull(useCase("   "))
    }
}
