package com.eduapp.backen.service

import com.eduapp.backen.dto.request.LoginRequest
import com.eduapp.backen.dto.request.RegisterRequest
import com.eduapp.backen.repository.LearningSpaceRepository
import com.eduapp.backen.repository.UserAccountRow
import com.eduapp.backen.repository.UserRepository
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import org.springframework.security.crypto.password.PasswordEncoder
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class AuthServiceTest {
    private val userRepository = mockk<UserRepository>()
    private val passwordEncoder = mockk<PasswordEncoder>()
    private val learningSpaceRepository = mockk<LearningSpaceRepository>()
    private val service = AuthService(userRepository, passwordEncoder, learningSpaceRepository)

    @Test
    fun `register should purge unexpected spaces for new user`() {
        val request = RegisterRequest(
            username = "new_user",
            password = "123456",
            displayName = "新同学",
            grade = "高一"
        )
        val now = LocalDateTime.of(2026, 3, 11, 12, 0)

        every { userRepository.findByUsername("new_user") } returns null
        every { passwordEncoder.encode("123456") } returns "hashed_pwd"
        every {
            userRepository.createUser(
                username = "new_user",
                passwordHash = "hashed_pwd",
                displayName = "新同学",
                avatarKey = "book",
                grade = "高一"
            )
        } returns UserAccountRow(
            id = 100L,
            username = "new_user",
            passwordHash = "hashed_pwd",
            displayName = "新同学",
            avatarKey = "book",
            grade = "高一",
            createdAt = now,
            updatedAt = now
        )
        every { learningSpaceRepository.hardDeleteByUser(100L) } returns 0

        val result = service.register(request)
        assertEquals(100L, result.userId)
        assertEquals("new_user", result.username)
        verify(exactly = 1) { learningSpaceRepository.hardDeleteByUser(100L) }
    }

    @Test
    fun `login should heal seed account password by username even when id is not seeded`() {
        val now = LocalDateTime.of(2026, 3, 24, 10, 0)
        val user = UserAccountRow(
            id = 100L,
            username = "demo",
            passwordHash = "legacy_hash",
            displayName = "demo",
            avatarKey = "book",
            grade = "grade1",
            createdAt = now,
            updatedAt = now
        )

        every { userRepository.findByUsername("demo") } returns user
        every { passwordEncoder.matches("password", "legacy_hash") } returns false
        every { passwordEncoder.encode("password") } returns "new_hash"
        every { userRepository.updatePasswordHash(100L, "new_hash") } just runs
        every { userRepository.touchUpdatedAt(100L) } just runs

        val response = service.login(LoginRequest(username = "demo", password = "password"))

        assertEquals(100L, response.userId)
        verify(exactly = 1) { userRepository.updatePasswordHash(100L, "new_hash") }
        verify(exactly = 1) { userRepository.touchUpdatedAt(100L) }
    }
}
