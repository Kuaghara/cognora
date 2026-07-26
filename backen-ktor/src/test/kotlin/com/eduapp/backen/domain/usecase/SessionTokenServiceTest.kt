package com.eduapp.backen.domain.usecase

import com.eduapp.backen.config.SessionConfig
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * 可变 Clock，允许测试中沿时间轴前进，从而触发过期逻辑。
 */
private class MutableClock(start: Instant) : Clock() {
    private var now: Instant = start

    override fun instant(): Instant = now
    override fun withZone(zone: ZoneId): Clock = Clock.fixed(now, zone)
    override fun getZone(): ZoneId = ZoneOffset.UTC

    fun advance(seconds: Long) {
        now = now.plusSeconds(seconds)
    }
}

class SessionTokenServiceTest {

    private val baseInstant = Instant.parse("2026-06-01T00:00:00Z")
    private val defaultConfig = SessionConfig(enabled = true, headerName = "X-Session-Token", ttlSeconds = 3600)

    @Test
    fun `issueToken returns non-empty string`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        val token = service.issueToken(1L)

        assertNotNull(token)
        assertTrue(token.isNotBlank(), "token should not be blank")
    }

    @Test
    fun `issuing two tokens returns different values`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        val token1 = service.issueToken(1L)
        val token2 = service.issueToken(1L)

        assertNotNull(token1)
        assertNotNull(token2)
        assertTrue(token1 != token2, "two issued tokens should differ")
    }

    @Test
    fun `resolveUserId with issued token returns correct userId`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        val token = service.issueToken(42L)
        val userId = service.resolveUserId(token)

        assertEquals(42L, userId)
    }

    @Test
    fun `resolveUserId with null token returns null`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        service.issueToken(1L)

        assertNull(service.resolveUserId(null))
    }

    @Test
    fun `resolveUserId with empty token returns null`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        service.issueToken(1L)

        assertNull(service.resolveUserId(""))
    }

    @Test
    fun `resolveUserId with blank token returns null`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        service.issueToken(1L)

        assertNull(service.resolveUserId("   "))
    }

    @Test
    fun `resolveUserId with random token returns null`() {
        val clock = Clock.fixed(baseInstant, ZoneOffset.UTC)
        val service = SessionTokenService(defaultConfig, clock)

        service.issueToken(1L)

        assertNull(service.resolveUserId("this-is-a-completely-random-token"))
    }

    @Test
    fun `resolveUserId returns null for expired token`() {
        // ttlSeconds=1 → coerceAtLeast(60) → actual TTL = 60s
        val config = SessionConfig(enabled = true, headerName = "X-Session-Token", ttlSeconds = 1)
        val mutableClock = MutableClock(baseInstant)
        val service = SessionTokenService(config, mutableClock)

        val token = service.issueToken(7L)
        assertEquals(7L, service.resolveUserId(token), "token should be valid right after issuance")

        // 前进 61 秒，确保超过 coerceAtLeast 后的 60 秒
        mutableClock.advance(61)

        assertNull(service.resolveUserId(token), "expired token should resolve to null")
    }

    @Test
    fun `token is still valid just before expiration boundary`() {
        val mutableClock = MutableClock(baseInstant)
        val service = SessionTokenService(defaultConfig, mutableClock)

        val token = service.issueToken(99L)
        assertEquals(99L, service.resolveUserId(token))

        // 前进 3599 秒（ttlSeconds=3600 是 coerceAtLeast 之后的，所以直接用）
        mutableClock.advance(3599)

        assertEquals(99L, service.resolveUserId(token), "token should still be valid before expiry")
    }
}
